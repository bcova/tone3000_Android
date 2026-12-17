#pragma once

// Listens to the clean guitar signal (before the amp) for the trainer.
//
// Like a referee with a stopwatch and a pitch pipe:
//   - on the audio thread, push() spots the instant each note is picked (an "onset") and
//     stamps it with the engine's frame clock, and keeps the raw signal in a ring;
//   - on another thread, poll() looks at the ring just after each onset to find that note's
//     pitch, and also reports the pitch ringing right now (for wait mode and tuning).
//   - Notes with no pick at all (hammer-ons, pull-offs, a soft finger pluck under a louder note)
//     are caught in poll() too: the pitch ringing now moves to a new note and stays there.
//
// push() is real-time safe. poll() allocates and must not run on the audio thread.

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

namespace ampengine
{

struct HeardNote
{
  int64_t frame = 0; // engine frame when the note was picked
  float hz = 0.0f; // 0 = pitch unclear
  float clarity = 0.0f;
  float levelDb = -120.0f; // loudness just after the pick
};

struct ListenerStatus
{
  int64_t frame = 0; // engine frames processed so far
  float hz = 0.0f; // pitch ringing now (0 = none)
  float clarity = 0.0f;
  float levelDb = -120.0f; // input level now (RMS)
  std::vector<HeardNote> notes; // notes picked since the last poll, oldest first
};

class NoteListener
{
public:
  explicit NoteListener(double sampleRate);

  void setActive(bool active) { mActive.store(active); }
  bool active() const { return mActive.load(); }
  /** Pick sensitivity: the quietest pick that counts, in dBFS (default -50). */
  void setThresholdDb(float db) { mThresholdDb.store(db); }

  /** Audio thread: the raw input of one block that starts at engine frame [frame]. */
  void push(const float* in, int numFrames, int64_t frame);

  /** Any other thread. */
  ListenerStatus poll();

  static constexpr int kRing = 1 << 16; // ~1.4 s at 48 kHz
  static constexpr int kWindow = 2048; // pitch window (~43 ms)

private:
  bool copyWindow(int64_t startFrame, float* out); // false if not fully recorded yet (or overwritten)
  void findUnpickedNote(ListenerStatus& status);

  const double mSampleRate;
  std::atomic<bool> mActive{false};
  std::atomic<float> mThresholdDb{-50.0f};

  // Ring of raw input, indexed by engine frame.
  std::unique_ptr<std::atomic<float>[]> mRing;
  std::atomic<int64_t> mWritten{0}; // frame just past the newest sample in the ring

  // Onset queue (audio thread writes, poll() reads).
  static constexpr int kQueue = 64;
  int64_t mQueue[kQueue] = {};
  std::atomic<uint32_t> mQueueHead{0}, mQueueTail{0};

  // Audio-thread detector state
  float mPrevIn = 0, mHp = 0, mPrevHp = 0, mFast = 0, mFastD = 0, mSlow = 0;
  float mFastCoef = 0, mSlowCoef = 0;
  // The fast envelopes over the last ~25 ms: the whole signal, and its slope (the pick's scrape,
  // which still stands out when a soft note follows a loud one).
  std::vector<float> mHistory, mHistoryD;
  int mHistoryPos = 0;
  int64_t mLastOnset = -1000000;
  std::atomic<float> mLevel{0.0f}; // smoothed power, for the meter

  // poll() state
  std::vector<int64_t> mPending; // onsets waiting for their pitch window
  std::vector<float> mScratch;
  float mBaseHz = 0.0f; // pitch of the last note heard (0 = unknown)
  float mCandHz = 0.0f; // a new pitch that may be a note with no pick
  int64_t mCandFrame = 0;
  int64_t mLastNoteFrame = -1000000;
};

} // namespace ampengine
