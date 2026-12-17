#include "NoteListener.h"

#include <algorithm>
#include <cmath>

#include "Tuner.h"

namespace ampengine
{

namespace
{
// The pitch window starts a little after the pick, skipping the scratchy attack.
constexpr double kSkipSeconds = 0.018;
constexpr double kRefractorySeconds = 0.06; // two picks closer than this count as one
constexpr float kRatio = 2.2f; // a pick: energy jumps ~3.4 dB within 25 ms
constexpr double kLookBack = 0.025;
constexpr float kMinHz = 60.0f; // drop C and up
constexpr float kMaxHz = 1400.0f;
// Notes with no pick: the pitch moves this far from the last note, then holds still for a moment.
constexpr float kLegatoSemis = 0.75f;
constexpr float kSteadySemis = 0.35f;
constexpr double kSteadySeconds = 0.03;
constexpr double kAfterPickSeconds = 0.12; // a pick's own pitch settles in this time

float semitones(float a, float b) { return 12.0f * std::log2(a / b); }

/** Distance between two pitches, ignoring a jump of an octave (a common pitch-detector slip). */
float noteDistance(float a, float b)
{
  const float d = std::fabs(semitones(a, b));
  return std::min(d, std::fabs(d - 12.0f));
}
} // namespace

NoteListener::NoteListener(double sampleRate)
: mSampleRate(sampleRate)
, mRing(new std::atomic<float>[kRing]())
{
  // 6 ms smooths out the wobble of low strings (82 Hz energy ripples at 164 Hz).
  mFastCoef = static_cast<float>(1.0 - std::exp(-1.0 / (0.006 * sampleRate)));
  mHistory.assign(static_cast<size_t>(kLookBack * sampleRate), 0.0f);
  mHistoryD = mHistory;
  mSlowCoef = static_cast<float>(1.0 - std::exp(-1.0 / (0.07 * sampleRate)));
  mScratch.resize(kWindow);
}

void NoteListener::push(const float* in, int numFrames, int64_t frame)
{
  if (!mActive.load(std::memory_order_relaxed))
  {
    mWritten.store(frame + numFrames, std::memory_order_release);
    return;
  }
  const float threshold = mThresholdDb.load(std::memory_order_relaxed);
  const float floorPower = std::pow(10.0f, threshold / 10.0f);
  const auto refractory = static_cast<int64_t>(kRefractorySeconds * mSampleRate);
  for (int i = 0; i < numFrames; ++i)
  {
    const float x = std::isfinite(in[i]) ? in[i] : 0.0f;
    mRing[(frame + i) & (kRing - 1)].store(x, std::memory_order_relaxed);
    // DC-blocking high-pass, then energy followers: fast (6 ms) for picks, slow (70 ms) for the meter.
    // A pick = the fast energy is kRatio times what it was 25 ms ago.
    mHp = x - mPrevIn + 0.995f * mHp;
    mPrevIn = x;
    const float e = mHp * mHp;
    const float d = mHp - mPrevHp;
    mPrevHp = mHp;
    mFast += (e - mFast) * mFastCoef;
    mFastD += (d * d - mFastD) * mFastCoef;
    mSlow += (e - mSlow) * mSlowCoef;
    const int64_t now = frame + i;
    const auto at = static_cast<size_t>(mHistoryPos);
    const float before = mHistory[at], beforeD = mHistoryD[at];
    mHistory[at] = mFast;
    mHistoryD[at] = mFastD;
    if (++mHistoryPos >= static_cast<int>(mHistory.size()))
      mHistoryPos = 0;
    const bool jump = (mFast > floorPower && mFast > kRatio * before)
                      || (mFastD > floorPower && mFastD > 2.0f * kRatio * beforeD);
    if (jump && now - mLastOnset > refractory)
    {
      mLastOnset = now;
      const uint32_t head = mQueueHead.load(std::memory_order_relaxed);
      if (head - mQueueTail.load(std::memory_order_acquire) < kQueue)
      {
        mQueue[head % kQueue] = now;
        mQueueHead.store(head + 1, std::memory_order_release);
      }
    }
  }
  mLevel.store(mSlow, std::memory_order_relaxed);
  mWritten.store(frame + numFrames, std::memory_order_release);
}

bool NoteListener::copyWindow(int64_t startFrame, float* out)
{
  const int64_t written = mWritten.load(std::memory_order_acquire);
  if (startFrame + kWindow > written || startFrame < written - kRing + 4096)
    return false;
  for (int i = 0; i < kWindow; ++i)
    out[i] = mRing[(startFrame + i) & (kRing - 1)].load(std::memory_order_relaxed);
  return true;
}

ListenerStatus NoteListener::poll()
{
  ListenerStatus status;
  status.frame = mWritten.load(std::memory_order_acquire);
  const float level = mLevel.load(std::memory_order_relaxed);
  status.levelDb = level > 1e-12f ? 10.0f * std::log10(level) : -120.0f;

  // New onsets
  uint32_t tail = mQueueTail.load(std::memory_order_relaxed);
  const uint32_t head = mQueueHead.load(std::memory_order_acquire);
  while (tail != head)
  {
    mPending.push_back(mQueue[tail % kQueue]);
    ++tail;
  }
  mQueueTail.store(tail, std::memory_order_release);

  // Pitch of each onset whose window has been recorded
  const auto skip = static_cast<int64_t>(kSkipSeconds * mSampleRate);
  size_t done = 0;
  for (; done < mPending.size(); ++done)
  {
    const int64_t onset = mPending[done];
    HeardNote note;
    note.frame = onset;
    if (!copyWindow(onset + skip, mScratch.data()))
    {
      if (onset + skip + kWindow > status.frame)
        break; // not recorded yet: try next poll
      status.notes.push_back(note); // too old (poll came very late): report without pitch
      continue;
    }
    double power = 0.0;
    for (float v : mScratch)
      power += double(v) * v;
    power /= kWindow;
    note.levelDb = power > 1e-12 ? static_cast<float>(10.0 * std::log10(power)) : -120.0f;
    const PitchResult p = detectPitch(mScratch.data(), kWindow, mSampleRate, kMinHz, kMaxHz);
    note.hz = p.hz;
    note.clarity = p.clarity;
    status.notes.push_back(note);
  }
  for (size_t k = 0; k < done; ++k)
  {
    mLastNoteFrame = mPending[k];
    mBaseHz = 0.0f; // set again below from the note's pitch, if it had one
  }
  if (!status.notes.empty() && status.notes.back().hz > 0.0f)
    mBaseHz = status.notes.back().hz;
  if (done > 0)
    mCandHz = 0.0f;
  mPending.erase(mPending.begin(), mPending.begin() + static_cast<long>(done));

  // The pitch ringing now
  if (mActive.load() && copyWindow(status.frame - kWindow, mScratch.data()))
  {
    const PitchResult p = detectPitch(mScratch.data(), kWindow, mSampleRate, kMinHz, kMaxHz);
    status.hz = p.hz;
    status.clarity = p.clarity;
    findUnpickedNote(status);
  }
  return status;
}

void NoteListener::findUnpickedNote(ListenerStatus& status)
{
  const int64_t windowMiddle = status.frame - kWindow / 2;
  const float floorDb = mThresholdDb.load(std::memory_order_relaxed);
  if (status.hz <= 0.0f || status.levelDb < floorDb || !mPending.empty()
      || windowMiddle - mLastNoteFrame < static_cast<int64_t>(kAfterPickSeconds * mSampleRate))
  {
    mCandHz = 0.0f;
    return;
  }
  if (mBaseHz <= 0.0f || noteDistance(status.hz, mBaseHz) < kLegatoSemis)
  {
    if (mBaseHz <= 0.0f)
      mBaseHz = status.hz;
    mCandHz = 0.0f;
    return;
  }
  if (mCandHz <= 0.0f || std::fabs(semitones(status.hz, mCandHz)) > kSteadySemis)
  {
    mCandHz = status.hz;
    mCandFrame = windowMiddle;
    return;
  }
  if (windowMiddle - mCandFrame < static_cast<int64_t>(kSteadySeconds * mSampleRate))
    return;
  HeardNote note;
  note.frame = mCandFrame;
  note.hz = status.hz;
  note.clarity = status.clarity;
  note.levelDb = status.levelDb;
  status.notes.push_back(note);
  mBaseHz = status.hz;
  mLastNoteFrame = mCandFrame;
  mCandHz = 0.0f;
}

} // namespace ampengine
