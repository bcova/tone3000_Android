#include "EngineCore.h"

#include <cstring>
#include <fstream>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <exception>
#include <filesystem>
#include <thread>

#include "NAM/get_dsp.h"

#if defined(__x86_64__) || defined(__i386__)
  #include <xmmintrin.h>
#endif

namespace ampengine
{
namespace
{

// NAM captures are normalized to this loudness, matching the desktop NAM plugin.
constexpr double kTargetLoudnessDb = -18.0;

float dbToGain(float db)
{
  return std::pow(10.0f, db / 20.0f);
}

// Tiny numbers ("denormals") can make the CPU crawl inside a neural network.
// Flush them to zero for the duration of a process() call.
class ScopedFlushDenormals
{
public:
  ScopedFlushDenormals()
  {
#if defined(__aarch64__)
    asm volatile("mrs %0, fpcr" : "=r"(mSaved));
    asm volatile("msr fpcr, %0" : : "r"(mSaved | (1ULL << 24)));
#elif defined(__x86_64__) || defined(__i386__)
    mSaved = _mm_getcsr();
    _mm_setcsr(static_cast<unsigned int>(mSaved) | 0x8040); // FTZ | DAZ
#endif
  }
  ~ScopedFlushDenormals()
  {
#if defined(__aarch64__)
    asm volatile("msr fpcr, %0" : : "r"(mSaved));
#elif defined(__x86_64__) || defined(__i386__)
    _mm_setcsr(static_cast<unsigned int>(mSaved));
#endif
  }

private:
  uint64_t mSaved = 0;
};

void updateMax(std::atomic<float>& value, float candidate)
{
  if (candidate > value.load(std::memory_order_relaxed))
    value.store(candidate, std::memory_order_relaxed);
}

} // namespace

EngineCore::EngineCore(double sampleRate)
: mSampleRate(sampleRate)
, mChain(new Chain())
, mScratch(kMaxFrames, 0.0f)
, mScratchR(kMaxFrames, 0.0f)
, mGateGains(kMaxFrames, 1.0f)
, mTunerRing(new std::atomic<float>[kTunerRing]())
, mRecorder(sampleRate)
, mJam(sampleRate)
, mListener(sampleRate)
, mLooper(sampleRate)
, mTrack(sampleRate)
, mMixL(kMaxFrames, 0.0f)
, mMixR(kMaxFrames, 0.0f)
{
  mGate.prepare(sampleRate);
}

EngineCore::~EngineCore()
{
  // No audio thread may be running by now (the owner stops streams first).
  delete mChain.exchange(nullptr);
}

void EngineCore::setInputGainDb(float db)
{
  mInputGainTarget.store(dbToGain(db));
}

void EngineCore::setOutputGainDb(float db)
{
  mOutputGainTarget.store(dbToGain(db));
}

namespace
{
/** Length of a WAV file in seconds (from its header), or -1 if it can't be read. */
double wavSeconds(const std::filesystem::path& path)
{
  std::ifstream f(path, std::ios::binary);
  char riff[12];
  if (!f.read(riff, 12) || std::memcmp(riff, "RIFF", 4) != 0 || std::memcmp(riff + 8, "WAVE", 4) != 0)
    return -1.0;
  uint32_t bytesPerSecond = 0;
  for (int guard = 0; guard < 64; ++guard)
  {
    char id[4];
    uint32_t size = 0;
    if (!f.read(id, 4) || !f.read(reinterpret_cast<char*>(&size), 4))
      return -1.0;
    if (std::memcmp(id, "fmt ", 4) == 0 && size >= 16)
    {
      char fmt[16];
      f.read(fmt, 16);
      std::memcpy(&bytesPerSecond, fmt + 8, 4);
      f.seekg(static_cast<std::streamoff>(size - 16 + (size & 1)), std::ios::cur);
    }
    else if (std::memcmp(id, "data", 4) == 0)
      return bytesPerSecond > 0 ? static_cast<double>(size) / bytesPerSecond : -1.0;
    else
      f.seekg(static_cast<std::streamoff>(size + (size & 1)), std::ios::cur);
  }
  return -1.0;
}
} // namespace

std::string EngineCore::loadBlock(int64_t id, const std::string& path)
{
  return loadBlockImpl(id, path, true);
}

std::string EngineCore::stageBlock(int64_t id, const std::string& path)
{
  return loadBlockImpl(id, path, false);
}

void EngineCore::replaceChain(const std::vector<int64_t>& ids)
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  std::vector<int64_t> order;
  for (int64_t id : ids)
    if (mBlocks.count(id) && std::find(order.begin(), order.end(), id) == order.end())
      order.push_back(id);
  for (auto it = mBlocks.begin(); it != mBlocks.end();)
  {
    if (std::find(order.begin(), order.end(), it->first) == order.end())
    {
      mRetired.push_back(it->second);
      it = mBlocks.erase(it);
    }
    else
      ++it;
  }
  mOrder = std::move(order);
  rebuildChainLocked();
}

std::string EngineCore::loadBlockImpl(int64_t id, const std::string& path, bool activate)
{
  const std::filesystem::path fsPath(path);
  std::string ext = fsPath.extension().string();
  std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
  if (ext != ".nam" && ext != ".wav")
    return "Unsupported file: use a .nam capture or a .wav impulse response.";

  // Staged blocks wait beside the playing chain, so allow room for both.
  const int limit = activate ? kMaxBlocks : 2 * kMaxBlocks;
  {
    std::lock_guard<std::mutex> lock(mEditMutex);
    if (mBlocks.find(id) == mBlocks.end() && static_cast<int>(mBlocks.size()) >= limit)
      return "The chain is full (" + std::to_string(kMaxBlocks) + " blocks).";
  }
  if (ext == ".wav")
  {
    const double seconds = wavSeconds(fsPath);
    if (seconds > kMaxIrSeconds)
      return "This .wav is " + std::to_string(static_cast<int>(seconds)) +
             " seconds long, too long for an impulse response (60 s max). It may be a capture sweep rather than an IR.";
  }

  // Slow part, done without holding the lock.
  auto block = std::make_shared<Block>();
  try
  {
    block->dsp = nam::get_dsp(fsPath);
  }
  catch (const std::exception& e)
  {
    return std::string("Could not load file: ") + e.what();
  }
  if (!block->dsp)
    return "Could not load file.";

  nam::DSP& dsp = *block->dsp;
  if (dsp.NumInputChannels() != 1 || dsp.NumOutputChannels() < 1)
    return "Unsupported file: expected a mono-input model.";

  // Allocate and warm up now, so the audio thread never has to.
  dsp.ResetAndPrewarm(mSampleRate, kMaxFrames);
  block->outBuffers.assign(dsp.NumOutputChannels(), std::vector<float>(kMaxFrames, 0.0f));
  for (auto& b : block->outBuffers)
    block->outPtrs.push_back(b.data());
  block->isIr = ext == ".wav";
  if (!block->isIr && dsp.HasInputLevel())
    block->inputLevelDbu = static_cast<float>(dsp.GetInputLevel());
  if (ext == ".nam" && dsp.HasLoudness())
    block->normalizeGain = static_cast<float>(std::pow(10.0, (kTargetLoudnessDb - dsp.GetLoudness()) / 20.0));

  std::lock_guard<std::mutex> lock(mEditMutex);
  auto it = mBlocks.find(id);
  if (it != mBlocks.end())
  {
    block->enabled.store(it->second->enabled.load()); // replacing keeps on/off state
    block->levelGain.store(it->second->levelGain.load()); // ...and its level
    block->appliedLevel = block->levelGain.load();
    mRetired.push_back(it->second);
    it->second = block;
  }
  else
  {
    if (static_cast<int>(mBlocks.size()) >= limit) // filled up while we were loading
      return "The chain is full (" + std::to_string(kMaxBlocks) + " blocks).";
    mBlocks.emplace(id, block);
    if (!activate)
      return ""; // silent until replaceChain()
    if (std::find(mOrder.begin(), mOrder.end(), id) == mOrder.end())
      mOrder.push_back(id);
  }
  rebuildChainLocked();
  return "";
}

void EngineCore::removeBlock(int64_t id)
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  auto it = mBlocks.find(id);
  if (it == mBlocks.end())
    return;
  mRetired.push_back(it->second);
  mBlocks.erase(it);
  rebuildChainLocked();
}

void EngineCore::setOrder(const std::vector<int64_t>& ids)
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  std::vector<int64_t> order;
  for (int64_t id : ids)
    if (std::find(order.begin(), order.end(), id) == order.end())
      order.push_back(id);
  // Keep any loaded blocks the caller didn't mention, after the listed ones.
  for (int64_t id : mOrder)
    if (std::find(order.begin(), order.end(), id) == order.end() && mBlocks.count(id))
      order.push_back(id);
  mOrder = std::move(order);
  rebuildChainLocked();
}

void EngineCore::setBlockEnabled(int64_t id, bool enabled)
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  auto it = mBlocks.find(id);
  if (it != mBlocks.end())
    it->second->enabled.store(enabled);
}

void EngineCore::setBlockLevelDb(int64_t id, float db)
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  auto it = mBlocks.find(id);
  if (it != mBlocks.end())
    it->second->levelGain.store(dbToGain(db));
}

bool EngineCore::hasBlock(int64_t id) const
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  return mBlocks.count(id) > 0;
}

int EngineCore::blockCount() const
{
  std::lock_guard<std::mutex> lock(mEditMutex);
  return static_cast<int>(mBlocks.size());
}

void EngineCore::rebuildChainLocked()
{
  auto* next = new Chain();
  next->blocks.reserve(mOrder.size());
  for (int64_t id : mOrder)
  {
    auto it = mBlocks.find(id);
    if (it != mBlocks.end())
      next->blocks.push_back(it->second.get());
  }
  Chain* old = mChain.exchange(next);
  // The audio thread may still be walking the old chain (and retired blocks).
  waitForAudioThread();
  delete old;
  mRetired.clear();
}

void EngineCore::waitForAudioThread()
{
  // If the audio thread is mid-callback it may still hold the old pointers.
  // Wait until that callback finishes; any later callback sees the new chain.
  const uint64_t seq = mProcessSeq.load();
  if ((seq & 1u) == 0)
    return;
  while (mProcessSeq.load() == seq)
    std::this_thread::sleep_for(std::chrono::microseconds(200));
}

PitchResult EngineCore::readTunerPitch()
{
  // Copy the latest window. The audio thread may overwrite the oldest samples meanwhile;
  // at worst one reading is a little off and the next one is fine.
  std::vector<float> window(kTunerWindow);
  const uint32_t end = mTunerWrite.load(std::memory_order_acquire);
  const uint32_t start = end - kTunerWindow;
  for (int i = 0; i < kTunerWindow; ++i)
    window[i] = mTunerRing[(start + i) & (kTunerRing - 1)].load(std::memory_order_relaxed);
  return detectPitch(window.data(), kTunerWindow, mSampleRate);
}

void EngineCore::runBlock(Block& block, float* left, float* right, bool& stereo, int numFrames, bool normalize,
                          bool calibrate, float interfaceDbu)
{
  // NAM blocks take one input: mix a stereo signal down first.
  if (stereo)
    for (int i = 0; i < numFrames; ++i)
      left[i] = 0.5f * (left[i] + right[i]);

  // Input calibration: feed the capture as if your guitar hit the real gear.
  if (calibrate && !std::isnan(block.inputLevelDbu))
  {
    const float g = dbToGain(interfaceDbu - block.inputLevelDbu);
    for (int i = 0; i < numFrames; ++i)
      left[i] *= g;
  }

  float* inPtr = left;
  block.dsp->process(&inPtr, block.outPtrs.data(), numFrames);

  // Output: loudness normalization (NAM) and the block's level, ramped to avoid clicks.
  const float base = normalize ? block.normalizeGain : 1.0f;
  const float target = block.levelGain.load(std::memory_order_relaxed);
  const float step = (target - block.appliedLevel) / static_cast<float>(numFrames);
  const bool twoOut = block.outPtrs.size() >= 2;
  const float* outL = block.outPtrs[0];
  const float* outR = twoOut ? block.outPtrs[1] : outL;
  float level = block.appliedLevel;
  for (int i = 0; i < numFrames; ++i)
  {
    level += step;
    left[i] = outL[i] * base * level;
    right[i] = outR[i] * base * level;
  }
  block.appliedLevel = target;
  stereo = twoOut;
}

void EngineCore::runEq(float* left, float* right, bool stereo, int numFrames)
{
  mToneStack.process(left, numFrames);
  if (stereo)
    mToneStackR.process(right, numFrames);
}

void EngineCore::process(const float* in, float* out, int numFrames)
{
  if (static_cast<int>(mTestR.size()) < numFrames)
    mTestR.resize(numFrames);
  process(in, out, mTestR.data(), numFrames);
  for (int i = 0; i < numFrames; ++i)
    out[i] = 0.5f * (out[i] + mTestR[i]);
}

void EngineCore::process(const float* in, float* outLeft, float* outRight, int numFrames)
{
  mProcessSeq.fetch_add(1); // now odd: "audio thread busy"
  const auto start = std::chrono::steady_clock::now();
  ScopedFlushDenormals noDenormals;
  const int64_t blockFrame = mFrames.load(std::memory_order_relaxed);
  mListener.push(in, numFrames, blockFrame);

  if (mTunerActive.load(std::memory_order_relaxed))
  {
    // Tuner mode: keep the raw guitar signal for pitch detection, and stay silent.
    uint32_t w = mTunerWrite.load(std::memory_order_relaxed);
    float peak = 0.0f;
    for (int i = 0; i < numFrames; ++i)
    {
      mTunerRing[w & (kTunerRing - 1)].store(in[i], std::memory_order_relaxed);
      ++w;
      peak = std::max(peak, std::fabs(in[i]));
    }
    mTunerWrite.store(w, std::memory_order_release);
    std::fill(outLeft, outLeft + numFrames, 0.0f);
    std::fill(outRight, outRight + numFrames, 0.0f);
    updateMax(mInputPeak, peak);
    mFrames.store(blockFrame + numFrames, std::memory_order_release);
    mProcessSeq.fetch_add(1);
    return;
  }

  const Chain* chain = mChain.load();
  const bool normalize = mNormalize.load(std::memory_order_relaxed);
  const bool calibrate = mCalibrate.load(std::memory_order_relaxed);
  const float interfaceDbu = mInterfaceDbu.load(std::memory_order_relaxed);
  const float inTarget = mInputGainTarget.load(std::memory_order_relaxed);
  const float outTarget = mOutputGainTarget.load(std::memory_order_relaxed);

  const bool gateOn = mGateEnabled.load(std::memory_order_relaxed);
  if (gateOn)
  {
    if (!mGateWasOn)
      mGate.reset();
    mGate.setThresholdDb(mGateThresholdDb.load(std::memory_order_relaxed));
  }
  mGateWasOn = gateOn;

  const bool eqOn = mEqEnabled.load(std::memory_order_relaxed);
  const bool eqBeforeCab = mEqBeforeCab.load(std::memory_order_relaxed);
  if (eqOn)
  {
    const float b = mBass.load(std::memory_order_relaxed);
    const float m = mMiddle.load(std::memory_order_relaxed);
    const float t = mTreble.load(std::memory_order_relaxed);
    if (b != mAppliedBass || m != mAppliedMiddle || t != mAppliedTreble)
    {
      mToneStack.setKnobs(mSampleRate, b, m, t); // a few cos/pow calls: fine on the audio thread
      mToneStackR.setKnobs(mSampleRate, b, m, t);
      mAppliedBass = b;
      mAppliedMiddle = m;
      mAppliedTreble = t;
    }
    if (!mEqWasOn)
    {
      mToneStack.reset();
      mToneStackR.reset();
    }
  }
  mEqWasOn = eqOn;

  float inPeak = 0.0f;
  float outPeak = 0.0f;
  float* bufL = mScratch.data();
  float* bufR = mScratchR.data();

  for (int offset = 0; offset < numFrames; offset += kMaxFrames)
  {
    const int n = std::min(kMaxFrames, numFrames - offset);
    bool stereo = false;

    // Ramp gains across the chunk so slider moves don't "zipper".
    const float inStep = (inTarget - mInputGain) / static_cast<float>(n);
    for (int i = 0; i < n; ++i)
    {
      mInputGain += inStep;
      const float s = in[offset + i] * mInputGain;
      inPeak = std::max(inPeak, std::fabs(s));
      bufL[i] = s;
    }
    mInputGain = inTarget;

    if (gateOn)
      mGate.detect(bufL, mGateGains.data(), n); // listen to the guitar before the chain

    bool eqDone = !eqOn;
    for (Block* block : chain->blocks)
    {
      if (!block->enabled.load(std::memory_order_relaxed))
        continue;
      if (!eqDone && eqBeforeCab && block->isIr)
      {
        runEq(bufL, bufR, stereo, n);
        eqDone = true;
      }
      runBlock(*block, bufL, bufR, stereo, n, normalize, calibrate, interfaceDbu);
    }

    if (!stereo)
      std::copy_n(bufL, n, bufR);
    if (gateOn)
    {
      NoiseGate::apply(bufL, mGateGains.data(), n);
      NoiseGate::apply(bufR, mGateGains.data(), n);
    }
    if (!eqDone)
      runEq(bufL, bufR, true, n);

    // The rig's sound, at output volume.
    const float outStep = (outTarget - mOutputGain) / static_cast<float>(n);
    for (int i = 0; i < n; ++i)
    {
      mOutputGain += outStep;
      float l = bufL[i] * mOutputGain;
      float r = bufR[i] * mOutputGain;
      bufL[i] = std::isfinite(l) ? l : 0.0f;
      bufR[i] = std::isfinite(r) ? r : 0.0f;
    }
    mOutputGain = outTarget;

    // Practice tools: looper (records the rig), backing track, drums.
    float* mixL = mMixL.data();
    float* mixR = mMixR.data();
    std::copy_n(bufL, n, mixL);
    std::copy_n(bufR, n, mixR);
    mLooper.setBarSamples(mJam.playing() ? mJam.barSamples() : 0.0);
    mLooper.process(bufL, bufR, mixL, mixR, n);
    mTrack.render(mixL, mixR, n);
    mJam.setClock(blockFrame + offset);
    const bool clickOnly = mJam.clickMode();
    if (!clickOnly)
      mJam.render(mixL, mixR, n); // jam tracks are part of recordings

    for (int i = 0; i < n; ++i)
    {
      outLeft[offset + i] = std::clamp(mixL[i], -1.0f, 1.0f); // protect ears and speakers
      outRight[offset + i] = std::clamp(mixR[i], -1.0f, 1.0f);
    }
    mRecorder.push(outLeft + offset, outRight + offset, n);

    if (clickOnly && mJam.render(outLeft + offset, outRight + offset, n)) // the click isn't recorded
    {
      for (int i = 0; i < n; ++i)
      {
        outLeft[offset + i] = std::clamp(outLeft[offset + i], -1.0f, 1.0f);
        outRight[offset + i] = std::clamp(outRight[offset + i], -1.0f, 1.0f);
      }
    }
    for (int i = 0; i < n; ++i)
      outPeak = std::max(outPeak, std::max(std::fabs(outLeft[offset + i]), std::fabs(outRight[offset + i])));
  }

  updateMax(mInputPeak, inPeak);
  updateMax(mOutputPeak, outPeak);
  if (numFrames > 0)
  {
    const double elapsed = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
    updateMax(mCpuLoad, static_cast<float>(elapsed / (numFrames / mSampleRate)));
  }

  mFrames.store(blockFrame + numFrames, std::memory_order_release);
  mProcessSeq.fetch_add(1); // even again: "audio thread idle"
}

} // namespace ampengine
