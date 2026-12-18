// Desktop tests for EngineCore: load NAM example models and a generated IR,
// push a guitar-like signal through, and check the output is sane and fast.

#include <array>
#include <atomic>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <random>
#include <string>
#include <thread>
#include <vector>

#include "EngineCore.h"

namespace fs = std::filesystem;
using ampengine::EngineCore;

static int gFailures = 0;

// Semitones between two pitches, ignoring a whole-octave slip.
static float noteDistanceHz(float a, float b)
{
  if (a <= 0 || b <= 0)
    return 99.0f;
  const float d = std::fabs(12.0f * std::log2(a / b));
  return std::min(d, std::fabs(d - 12.0f));
}

#define CHECK(cond, msg)                                                                                               \
  do                                                                                                                   \
  {                                                                                                                    \
    if (!(cond))                                                                                                       \
    {                                                                                                                  \
      std::printf("  FAIL: %s (%s:%d)\n", msg, __FILE__, __LINE__);                                                    \
      ++gFailures;                                                                                                     \
    }                                                                                                                  \
  } while (0)

constexpr double kRate = 48000.0;

// Plucked-string-ish test signal: decaying 110 Hz tone with harmonics.
static std::vector<float> makeGuitarish(int frames)
{
  std::vector<float> v(frames);
  for (int i = 0; i < frames; ++i)
  {
    const double t = i / kRate;
    const double env = std::exp(-3.0 * std::fmod(t, 1.0));
    v[i] = static_cast<float>(0.3 * env
                              * (std::sin(2 * M_PI * 110 * t) + 0.5 * std::sin(2 * M_PI * 220 * t)
                                 + 0.25 * std::sin(2 * M_PI * 330 * t)));
  }
  return v;
}

// Writes a mono 16-bit WAV with a decaying-noise "cabinet" impulse response.
static void writeTestIr(const fs::path& path, int length, int sampleRate)
{
  std::mt19937 rng(42);
  std::normal_distribution<float> noise(0.0f, 1.0f);
  std::vector<int16_t> samples(length);
  for (int i = 0; i < length; ++i)
  {
    const float v = (i == 0 ? 1.0f : 0.3f * noise(rng)) * std::exp(-8.0f * i / length);
    samples[i] = static_cast<int16_t>(std::clamp(v, -1.0f, 1.0f) * 32767.0f);
  }
  auto put32 = [](std::ofstream& f, uint32_t v) { f.write(reinterpret_cast<const char*>(&v), 4); };
  auto put16 = [](std::ofstream& f, uint16_t v) { f.write(reinterpret_cast<const char*>(&v), 2); };
  std::ofstream f(path, std::ios::binary);
  const uint32_t dataBytes = static_cast<uint32_t>(length * 2);
  f.write("RIFF", 4);
  put32(f, 36 + dataBytes);
  f.write("WAVEfmt ", 8);
  put32(f, 16);
  put16(f, 1); // PCM
  put16(f, 1); // mono
  put32(f, static_cast<uint32_t>(sampleRate));
  put32(f, static_cast<uint32_t>(sampleRate * 2));
  put16(f, 2);
  put16(f, 16);
  f.write("data", 4);
  put32(f, dataBytes);
  f.write(reinterpret_cast<const char*>(samples.data()), dataBytes);
}

// RMS level (dB) of the second half of `signal` after running it through `core`.
static double renderDb(EngineCore& core, const std::vector<float>& signal)
{
  std::vector<float> out(signal.size());
  for (size_t pos = 0; pos + 256 <= signal.size(); pos += 256)
    core.process(signal.data() + pos, out.data() + pos, 256);
  double sum = 0;
  const size_t start = out.size() / 2;
  for (size_t i = start; i < out.size(); ++i)
    sum += double(out[i]) * out[i];
  return 10.0 * std::log10(sum / (out.size() - start) + 1e-20);
}

static std::vector<float> sine(double freq, double amp, int frames)
{
  std::vector<float> v(frames);
  for (int i = 0; i < frames; ++i)
    v[i] = static_cast<float>(amp * std::sin(2 * M_PI * freq * i / kRate));
  return v;
}


// Writes a stereo 16-bit WAV IR whose left and right channels differ.
static void writeStereoIr(const fs::path& path, int length, int sampleRate)
{
  std::mt19937 rng(9);
  std::normal_distribution<float> noise(0.0f, 1.0f);
  std::vector<int16_t> samples(length * 2);
  for (int i = 0; i < length; ++i)
  {
    const float env = std::exp(-8.0f * i / length);
    samples[i * 2] = static_cast<int16_t>(std::clamp((i == 0 ? 0.9f : 0.3f * noise(rng)) * env, -1.0f, 1.0f) * 32767);
    samples[i * 2 + 1] = static_cast<int16_t>(std::clamp((i == 3 ? 0.6f : 0.2f * noise(rng)) * env, -1.0f, 1.0f) * 32767);
  }
  auto put32 = [](std::ofstream& f, uint32_t v) { f.write(reinterpret_cast<const char*>(&v), 4); };
  auto put16 = [](std::ofstream& f, uint16_t v) { f.write(reinterpret_cast<const char*>(&v), 2); };
  std::ofstream f(path, std::ios::binary);
  const uint32_t dataBytes = static_cast<uint32_t>(samples.size() * 2);
  f.write("RIFF", 4);
  put32(f, 36 + dataBytes);
  f.write("WAVEfmt ", 8);
  put32(f, 16);
  put16(f, 1);
  put16(f, 2);
  put32(f, static_cast<uint32_t>(sampleRate));
  put32(f, static_cast<uint32_t>(sampleRate * 4));
  put16(f, 4);
  put16(f, 16);
  f.write("data", 4);
  put32(f, dataBytes);
  f.write(reinterpret_cast<const char*>(samples.data()), dataBytes);
}

struct RunStats
{
  bool allFinite = true;
  float peak = 0.0f;
  double realtimeFactor = 0.0; // >1 means faster than real time
};

static RunStats runSignal(EngineCore& core, const std::vector<float>& input, int block)
{
  RunStats stats;
  std::vector<float> out(block);
  const auto start = std::chrono::steady_clock::now();
  for (size_t pos = 0; pos + block <= input.size(); pos += block)
  {
    core.process(input.data() + pos, out.data(), block);
    for (float s : out)
    {
      stats.allFinite = stats.allFinite && std::isfinite(s);
      stats.peak = std::max(stats.peak, std::fabs(s));
    }
  }
  const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
  stats.realtimeFactor = (input.size() / kRate) / secs;
  return stats;
}

int main()
{
  const fs::path models = NAM_EXAMPLE_MODELS;
  const fs::path tmp = fs::temp_directory_path() / "engine_test";
  fs::create_directories(tmp);
  const auto input = makeGuitarish(static_cast<int>(kRate * 3));

  std::printf("1) Pass-through with nothing loaded\n");
  {
    EngineCore core(kRate);
    auto s = runSignal(core, input, 192);
    CHECK(s.allFinite, "output finite");
    CHECK(std::fabs(s.peak - 0.3f * 1.6f) < 0.2f, "dry signal passes through at unity gain");
  }

  std::printf("2) Rejects bad files\n");
  {
    EngineCore core(kRate);
    CHECK(!core.loadBlock(1, (tmp / "missing.nam").string()).empty(), "missing .nam reports an error");
    CHECK(!core.loadBlock(1, (tmp / "x.txt").string()).empty(), "unsupported extension reports an error");
    std::ofstream(tmp / "garbage.nam") << "not json";
    CHECK(!core.loadBlock(1, (tmp / "garbage.nam").string()).empty(), "corrupt .nam reports an error");
    CHECK(core.blockCount() == 0, "no blocks after failures");
    // A 61-second "IR" is almost always a capture sweep: refused with a clear reason.
    writeTestIr(tmp / "sweep.wav", 61 * 8000, 8000);
    const std::string err = core.loadBlock(1, (tmp / "sweep.wav").string());
    std::printf("   long IR: %s\n", err.c_str());
    CHECK(err.find("too long") != std::string::npos, "IR over 60 s refused");
    writeTestIr(tmp / "room.wav", 5 * 8000, 8000);
    CHECK(core.loadBlock(2, (tmp / "room.wav").string()).empty(), "5 s room IR still loads");
  }

  std::printf("3) Each example model, 128-frame blocks\n");
  for (const char* name : {"lstm.nam", "wavenet.nam", "wavenet_a1_standard.nam", "A2.nam"})
  {
    EngineCore core(kRate);
    const std::string err = core.loadBlock(1, (models / name).string());
    CHECK(err.empty(), (std::string("load ") + name + ": " + err).c_str());
    if (!err.empty())
      continue;
    auto s = runSignal(core, input, 128);
    std::printf("   %-26s peak %.3f  speed %.1fx real time  cpu %.0f%%\n", name, s.peak, s.realtimeFactor,
                core.takeCpuLoad() * 100);
    CHECK(s.allFinite, "output finite");
    CHECK(s.peak > 1e-4f, "model produces sound");
  }

  writeTestIr(tmp / "cab.wav", 2048, 44100); // different rate: exercises resampling

  std::printf("4b) Gapless preset switch: staged blocks are silent until the swap\n");
  {
    EngineCore playing(kRate), reference(kRate);
    CHECK(playing.loadBlock(1, (models / "wavenet.nam").string()).empty(), "playing chain loads");
    CHECK(reference.loadBlock(1, (models / "wavenet.nam").string()).empty(), "reference chain loads");
    // The next preset: an LSTM amp and a cab, loaded beside the playing chain.
    CHECK(playing.stageBlock(10, (models / "lstm.nam").string()).empty(), "stage amp");
    CHECK(playing.stageBlock(11, (tmp / "cab.wav").string()).empty(), "stage cab");
    const auto a = runSignal(playing, input, 192);
    const auto b = runSignal(reference, input, 192);
    CHECK(std::fabs(a.peak - b.peak) < 1e-6f, "staged blocks don't change the sound");
    playing.replaceChain({10, 11});
    CHECK(playing.blockCount() == 2 && !playing.hasBlock(1), "swap: exactly the new chain");
    const auto c = runSignal(playing, input, 192);
    CHECK(c.allFinite && c.peak > 1e-4f && std::fabs(c.peak - a.peak) > 1e-3f, "swap: the new chain plays");
    // A full chain can still stage a full next preset.
    EngineCore full(kRate);
    for (int i = 0; i < EngineCore::kMaxBlocks; ++i)
      full.loadBlock(100 + i, (tmp / "cab.wav").string());
    bool stagedAll = true;
    for (int i = 0; i < EngineCore::kMaxBlocks; ++i)
      stagedAll = stagedAll && full.stageBlock(200 + i, (tmp / "cab.wav").string()).empty();
    CHECK(stagedAll, "8 blocks staged beside 8 playing");
    std::vector<int64_t> next;
    for (int i = 0; i < EngineCore::kMaxBlocks; ++i)
      next.push_back(200 + i);
    full.replaceChain(next);
    CHECK(full.blockCount() == EngineCore::kMaxBlocks, "swap leaves 8");
  }

  std::printf("4c) Branch and merge: two lanes, mix, polarity, solo, mono\n");
  {
    // Renders the whole input in stereo; returns left and right.
    auto stereoRun = [&](EngineCore& core) {
      std::vector<float> L(input.size()), R(input.size());
      for (size_t pos = 0; pos + 240 <= input.size(); pos += 240)
        core.process(input.data() + pos, L.data() + pos, R.data() + pos, 240);
      return std::array<std::vector<float>, 2>{L, R};
    };
    // Both skip the first 10 ms, where a mix change fades in (no clicks).
    auto maxDiff = [](const std::vector<float>& a, const std::vector<float>& b) {
      float d = 0;
      for (size_t i = 480; i < a.size(); ++i)
        d = std::max(d, std::fabs(a[i] - b[i]));
      return d;
    };
    auto peakOf = [](const std::vector<float>& a) {
      float p = 0;
      for (size_t i = 480; i < a.size(); ++i)
        p = std::max(p, std::fabs(a[i]));
      return p;
    };
    const std::string amp = (models / "wavenet.nam").string(), cab = (tmp / "cab.wav").string();
    using L = EngineCore;

    EngineCore ref(kRate); // amp -> cab, the plain way
    ref.loadBlock(1, amp);
    ref.loadBlock(2, cab);
    const auto r = stereoRun(ref);

    // One amp into two identical cabs (a fresh rig each time, so the amp starts from silence).
    auto twoCabs = [&](float balance, bool flipB, int solo, bool mono) {
      EngineCore two(kRate);
      two.loadBlock(1, amp);
      two.loadBlock(2, cab);
      two.loadBlock(3, cab);
      two.setRouting({1, 2, 3}, {L::kMain, L::kLaneA, L::kLaneB}, true);
      two.setLaneMix(balance, -1, 1, flipB, solo, mono);
      return stereoRun(two);
    };
    auto t = twoCabs(0, false, 0, false);
    CHECK(maxDiff(t[0], r[0]) < 1e-4f && maxDiff(t[1], r[1]) < 1e-4f, "split: amp into two cabs = A left, B right");

    // Flip lane B's polarity and fold to mono: the two identical lanes cancel out.
    t = twoCabs(0, true, 0, true);
    CHECK(peakOf(t[0]) < 1e-4f && peakOf(t[1]) < 1e-4f, "polarity flip + mono: identical lanes cancel");

    // Solo A: only the left side plays.
    t = twoCabs(0, false, 1, false);
    CHECK(maxDiff(t[0], r[0]) < 1e-4f && peakOf(t[1]) < 1e-4f, "solo A: lane B silent");

    // Balance all the way to B: lane A silent.
    t = twoCabs(1, false, 0, false);
    CHECK(peakOf(t[0]) < 1e-4f && maxDiff(t[1], r[1]) < 1e-4f, "balance to B: lane A silent");

    // Mono out without flipping: both sides the same, at the plain chain's level.
    t = twoCabs(0, false, 0, true);
    CHECK(maxDiff(t[0], t[1]) < 1e-6f && maxDiff(t[0], r[0]) < 1e-4f, "mono out: same on both sides");

    // Merged and centered: two identical lanes into a shared cab = the plain chain with two cabs.
    EngineCore serial(kRate);
    serial.loadBlock(1, amp);
    serial.loadBlock(2, cab);
    serial.loadBlock(4, cab);
    const auto s2 = stereoRun(serial);
    EngineCore merged(kRate);
    merged.loadBlock(1, amp);
    merged.loadBlock(2, cab);
    merged.loadBlock(3, cab);
    merged.loadBlock(4, cab);
    merged.setRouting({1, 2, 3, 4}, {L::kMain, L::kLaneA, L::kLaneB, L::kAfter}, true);
    merged.setLaneMix(0, 0, 0, false, 0, false);
    const auto m = stereoRun(merged);
    CHECK(maxDiff(m[0], s2[0]) < 1e-3f && maxDiff(m[1], s2[1]) < 1e-3f, "merge: centered lanes at unity into the shared cab");

    // Dry next to wet: lane A empty (dry), lane B has the amp.
    EngineCore dryWet(kRate);
    dryWet.loadBlock(1, amp);
    dryWet.setRouting({1}, {L::kLaneB}, true);
    const auto d = stereoRun(dryWet);
    CHECK(maxDiff(d[0], input) < 1e-4f && peakOf(d[1]) > 1e-3f && maxDiff(d[1], input) > 1e-2f, "dry left, amp right");

    // Not split: lanes are ignored and it's one line again.
    EngineCore line(kRate);
    line.loadBlock(1, amp);
    line.loadBlock(2, cab);
    line.setRouting({1, 2}, {L::kMain, L::kLaneB}, false);
    const auto ln = stereoRun(line);
    CHECK(maxDiff(ln[0], r[0]) < 1e-4f, "split off: plain chain");

    // Gapless preset switch into a split rig.
    EngineCore sw(kRate);
    sw.loadBlock(1, amp);
    sw.stageBlock(10, amp);
    sw.stageBlock(11, cab);
    sw.stageBlock(12, cab);
    sw.replaceChain({10, 11, 12}, {L::kMain, L::kLaneA, L::kLaneB}, true);
    sw.setLaneMix(0, -1, 1, false, 0, false);
    const auto w = stereoRun(sw);
    CHECK(sw.blockCount() == 3 && !sw.hasBlock(1), "swap into a split rig: exactly the new blocks");
    CHECK(maxDiff(w[0], r[0]) < 1e-4f && maxDiff(w[1], r[1]) < 1e-4f, "swap into a split rig: plays both lanes");
  }

  std::printf("4) Pedal -> amp -> cab chain, odd block size\n");
  {
    EngineCore core(kRate);
    CHECK(core.loadBlock(10, (models / "lstm.nam").string()).empty(), "load pedal");
    CHECK(core.loadBlock(20, (models / "A2.nam").string()).empty(), "load amp");
    const std::string err = core.loadBlock(30, (tmp / "cab.wav").string());
    CHECK(err.empty(), ("load IR: " + err).c_str());
    CHECK(core.blockCount() == 3, "three blocks");
    auto s = runSignal(core, input, 333); // not a power of two, on purpose
    std::printf("   pedal+amp+cab              peak %.3f  speed %.1fx real time\n", s.peak, s.realtimeFactor);
    CHECK(s.allFinite, "output finite");
    CHECK(s.peak > 1e-4f, "chain produces sound");

    std::vector<float> big(EngineCore::kMaxFrames * 3 + 17, 0.1f), out(big.size());
    core.process(big.data(), out.data(), static_cast<int>(big.size()));
    bool finite = true;
    for (float v : out)
      finite = finite && std::isfinite(v);
    CHECK(finite, "oversized callback handled");
    CHECK(core.takeCpuLoad() > 0.0f, "CPU meter reports load");
    CHECK(core.takeCpuLoad() == 0.0f, "CPU meter resets after reading");
  }

  std::printf("5) Order matters, remove, replace, limits\n");
  {
    // Two different chains of the same blocks should sound different (nonlinear models).
    auto render = [&](const std::vector<int64_t>& order) {
      EngineCore core(kRate);
      core.loadBlock(1, (models / "lstm.nam").string());
      core.loadBlock(2, (models / "wavenet.nam").string());
      core.setNormalize(false);
      core.setOrder(order);
      std::vector<float> out(input.size());
      for (size_t pos = 0; pos + 256 <= input.size(); pos += 256)
        core.process(input.data() + pos, out.data() + pos, 256);
      return out;
    };
    auto a = render({1, 2});
    auto b = render({2, 1});
    double diff = 0;
    for (size_t i = 0; i < a.size(); ++i)
      diff += std::fabs(a[i] - b[i]);
    CHECK(diff > 1.0, "reordering blocks changes the sound");

    EngineCore core(kRate);
    CHECK(core.loadBlock(1, (models / "lstm.nam").string()).empty(), "load");
    CHECK(core.loadBlock(1, (models / "wavenet.nam").string()).empty(), "replace same id");
    CHECK(core.blockCount() == 1, "replacing keeps one block");
    core.setBlockEnabled(1, false);
    runSignal(core, input, 256);
    auto s = runSignal(core, input, 256);
    CHECK(std::fabs(s.peak - 0.48f) < 0.1f, "disabled block passes dry signal");
    CHECK(core.loadBlock(1, (models / "lstm.nam").string()).empty(), "replace while disabled");
    s = runSignal(core, input, 256);
    CHECK(std::fabs(s.peak - 0.48f) < 0.1f, "replacement keeps the block disabled");
    core.removeBlock(1);
    CHECK(core.blockCount() == 0, "remove");
    core.setOrder({5, 6, 7}); // unknown ids are ignored
    for (int i = 0; i < EngineCore::kMaxBlocks; ++i)
      CHECK(core.loadBlock(100 + i, (models / "lstm.nam").string()).empty(), "fill chain");
    CHECK(!core.loadBlock(999, (models / "lstm.nam").string()).empty(), "chain limit enforced");
    CHECK(core.loadBlock(100, (models / "wavenet.nam").string()).empty(), "replace allowed when full");
  }

  std::printf("6) Gain controls\n");
  {
    EngineCore core(kRate);
    core.setOutputGainDb(-6.0f);
    runSignal(core, input, 256); // let gain ramp settle
    auto s = runSignal(core, input, 256);
    CHECK(std::fabs(s.peak - 0.48f * 0.501f) < 0.05f, "-6 dB output gain halves the level");
    core.takeInputPeak();
    std::vector<float> in(256, 0.25f), out(256);
    core.process(in.data(), out.data(), 256);
    CHECK(std::fabs(core.takeInputPeak() - 0.25f) < 1e-3f, "input meter reads the peak");
    CHECK(core.takeInputPeak() == 0.0f, "meter resets after reading");
  }

  std::printf("7) Edit the chain while audio is running (thread safety)\n");
  {
    EngineCore core(kRate);
    std::atomic<bool> running{true};
    std::atomic<bool> finite{true};
    std::atomic<long> blocks{0};
    std::thread audio([&] {
      std::vector<float> out(128);
      size_t pos = 0;
      while (running.load())
      {
        core.process(input.data() + pos, out.data(), 128);
        for (float v : out)
          if (!std::isfinite(v))
            finite = false;
        pos = (pos + 128) % (input.size() - 128);
        ++blocks;
      }
    });
    const char* names[] = {"lstm.nam", "wavenet.nam", "wavenet_a1_standard.nam"};
    for (int i = 0; i < 12; ++i)
    {
      CHECK(core.loadBlock(i % 4, (models / names[i % 3]).string()).empty(), "load while running");
      core.setOrder({3, 2, 1, 0});
      core.setBlockEnabled(i % 4, i % 2 == 0);
      if (i % 5 == 4)
        core.removeBlock(i % 4);
    }
    CHECK(core.loadBlock(9, (tmp / "cab.wav").string()).empty(), "IR load while running");
    core.setOrder({9, 0, 1});
    core.removeBlock(9);
    running = false;
    audio.join();
    std::printf("   processed %ld blocks during chain edits\n", blocks.load());
    CHECK(finite.load(), "output stayed finite during edits");
  }

  std::printf("8) EQ (bass/middle/treble) and noise gate\n");
  {
    const int n = static_cast<int>(kRate); // 1 second
    const auto low = sine(60, 0.1, n), mid = sine(425, 0.1, n), high = sine(8000, 0.1, n);
    auto dbWith = [&](const std::vector<float>& sig, bool on, float b, float m, float t) {
      EngineCore core(kRate);
      core.setEq(on, b, m, t);
      return renderDb(core, sig);
    };
    const double ref = dbWith(low, false, 5, 5, 5);
    CHECK(std::fabs(dbWith(low, true, 5, 5, 5) - ref) < 0.1, "EQ at 5/5/5 is flat");
    const double bassBoost = dbWith(low, true, 10, 5, 5) - ref;
    const double midCut = dbWith(mid, true, 5, 0, 5) - dbWith(mid, false, 5, 5, 5);
    const double trebleCut = dbWith(high, true, 5, 5, 0) - dbWith(high, false, 5, 5, 5);
    std::printf("   bass 10: %+.1f dB @60Hz, middle 0: %+.1f dB @425Hz, treble 0: %+.1f dB @8kHz\n", bassBoost,
                midCut, trebleCut);
    CHECK(bassBoost > 17 && bassBoost < 21, "bass 10 boosts lows by ~20 dB");
    CHECK(midCut < -13 && midCut > -16, "middle 0 cuts mids by ~15 dB");
    CHECK(trebleCut < -8.5 && trebleCut > -10.5, "treble 0 cuts highs by ~10 dB");

    // Gate: quiet hiss (-70 dB) under a -50 dB threshold gets silenced; playing passes.
    std::mt19937 rng(7);
    std::normal_distribution<float> noise(0.0f, 0.0003f);
    std::vector<float> hiss(n);
    for (auto& s : hiss)
      s = noise(rng);
    auto gated = [&](const std::vector<float>& sig, bool on) {
      EngineCore core(kRate);
      core.setGate(on, -50.0f);
      return renderDb(core, sig);
    };
    const double hissOff = gated(hiss, false), hissOn = gated(hiss, true);
    const double playOff = gated(low, false), playOn = gated(low, true);
    std::printf("   gate: hiss %.1f -> %.1f dB, playing %.1f -> %.1f dB\n", hissOff, hissOn, playOff, playOn);
    CHECK(hissOn < hissOff - 40, "gate silences hiss below the threshold");
    CHECK(std::fabs(playOn - playOff) < 0.5, "gate leaves playing untouched");
  }

  std::printf("9) Tuner\n");
  {
    // Pure pitch detection on strings of a guitar (and a low bass/7-string note).
    struct Note { const char* name; double hz; };
    for (Note note : {Note{"B0 (7-str/bass)", 30.87}, Note{"E2", 82.41}, Note{"A2", 110.0}, Note{"D3", 146.83},
                      Note{"G3", 196.0}, Note{"B3", 246.94}, Note{"E4", 329.63}, Note{"E5 (12th fret)", 659.26}})
    {
      // Guitar-like: fundamental + harmonics.
      std::vector<float> x(4096);
      for (int i = 0; i < 4096; ++i)
      {
        const double t = i / kRate;
        x[i] = static_cast<float>(0.2 * std::sin(2 * M_PI * note.hz * t) + 0.15 * std::sin(2 * M_PI * 2 * note.hz * t)
                                  + 0.08 * std::sin(2 * M_PI * 3 * note.hz * t));
      }
      auto r = ampengine::detectPitch(x.data(), 4096, kRate);
      const double cents = 1200.0 * std::log2(r.hz / note.hz);
      std::printf("   %-16s %7.2f Hz -> %7.2f Hz (%+.2f cents)\n", note.name, note.hz, r.hz, cents);
      CHECK(std::fabs(cents) < 2.0, "pitch within 2 cents");
    }
    std::vector<float> quiet(4096, 0.0f);
    CHECK(ampengine::detectPitch(quiet.data(), 4096, kRate).hz == 0.0f, "silence gives no pitch");

    // Through the engine: tuner mode mutes the output and reads the input.
    EngineCore core(kRate);
    CHECK(core.loadBlock(1, (models / "lstm.nam").string()).empty(), "load");
    core.setTunerActive(true);
    const auto a2 = sine(110.0, 0.2, 9600);
    std::vector<float> out(256);
    float outPeak = 0.0f;
    for (size_t pos = 0; pos + 256 <= a2.size(); pos += 256)
    {
      core.process(a2.data() + pos, out.data(), 256);
      for (float v : out)
        outPeak = std::max(outPeak, std::fabs(v));
    }
    CHECK(outPeak == 0.0f, "output muted while tuning");
    auto r = core.readTunerPitch();
    CHECK(std::fabs(r.hz - 110.0f) < 0.5f, "engine tuner reads A2");
    core.setTunerActive(false);
    for (size_t pos = 0; pos + 256 <= a2.size(); pos += 256)
      core.process(a2.data() + pos, out.data(), 256);
    CHECK(std::fabs(out[100]) > 0.0f, "sound returns after tuning");
  }

  std::printf("10) Stereo, block level, calibration, EQ position, recording\n");
  {
    writeStereoIr(tmp / "stereo.wav", 1024, 48000);
    std::vector<float> L(256), R(256);
    auto render = [&](EngineCore& core, const std::vector<float>& sig) {
      double diff = 0, energyL = 0, energyR = 0;
      for (size_t pos = 0; pos + 256 <= sig.size(); pos += 256)
      {
        core.process(sig.data() + pos, L.data(), R.data(), 256);
        for (int i = 0; i < 256; ++i)
        {
          diff += std::fabs(L[i] - R[i]);
          energyL += L[i] * L[i];
          energyR += R[i] * R[i];
        }
      }
      return std::array<double, 3>{diff, energyL, energyR};
    };
    {
      EngineCore core(kRate);
      CHECK(core.loadBlock(1, (tmp / "stereo.wav").string()).empty(), "load stereo IR");
      auto r = render(core, input);
      CHECK(r[0] > 1.0 && r[1] > 0 && r[2] > 0, "stereo IR gives different left and right");
    }
    {
      EngineCore core(kRate);
      CHECK(core.loadBlock(1, (tmp / "cab.wav").string()).empty(), "load mono IR");
      CHECK(render(core, input)[0] == 0.0, "mono IR gives identical left and right");
      // A NAM block after a stereo IR gets the mix and makes it mono again.
      CHECK(core.loadBlock(2, (tmp / "stereo.wav").string()).empty(), "load");
      CHECK(core.loadBlock(3, (models / "lstm.nam").string()).empty(), "load");
      core.setOrder({2, 3});
      auto r = render(core, input);
      CHECK(r[0] == 0.0 && r[1] > 0, "mono block after stereo IR is mono and audible");
    }
    {
      EngineCore core(kRate);
      core.setNormalize(false);
      CHECK(core.loadBlock(1, (tmp / "cab.wav").string()).empty(), "load");
      const double base = renderDb(core, input);
      core.setBlockLevelDb(1, -6.0f);
      const double trimmed = renderDb(core, input);
      std::printf("   block level -6 dB: %.2f dB change\n", trimmed - base);
      CHECK(std::fabs((trimmed - base) + 6.0) < 0.2, "block level trims by 6 dB");
    }
    {
      // lstm.nam was captured at 18.3 dBu. With a 12 dBu interface, calibration
      // turns the signal into the capture down by 6.3 dB; the IR in front is unaffected.
      const auto quiet = sine(110.0, 0.05, static_cast<int>(kRate));
      EngineCore off(kRate), on(kRate);
      for (EngineCore* core : {&off, &on})
      {
        core->setNormalize(false);
        CHECK(core->loadBlock(1, (models / "lstm.nam").string()).empty(), "load");
      }
      on.setInputCalibration(true, 12.0f);
      const double dOff = renderDb(off, quiet), dOn = renderDb(on, quiet);
      std::printf("   calibration (12 dBu interface, 18.3 dBu capture): %.2f -> %.2f dB\n", dOff, dOn);
      CHECK(dOn < dOff - 1.0, "calibration lowers the drive into a hotter capture");
    }
    {
      EngineCore after(kRate), before(kRate);
      for (EngineCore* core : {&after, &before})
      {
        CHECK(core->loadBlock(1, (models / "lstm.nam").string()).empty(), "load amp");
        CHECK(core->loadBlock(2, (tmp / "cab.wav").string()).empty(), "load cab");
        core->setEq(true, 10, 5, 0);
      }
      before.setEqBeforeCab(true);
      std::vector<float> a(input.size()), b(input.size());
      for (size_t pos = 0; pos + 256 <= input.size(); pos += 256)
      {
        after.process(input.data() + pos, a.data() + pos, 256);
        before.process(input.data() + pos, b.data() + pos, 256);
      }
      double diff = 0;
      bool finite = true;
      for (size_t i = 0; i < a.size(); ++i)
      {
        diff += std::fabs(a[i] - b[i]);
        finite = finite && std::isfinite(a[i]) && std::isfinite(b[i]);
      }
      CHECK(finite, "EQ before/after cab stays finite");
      // Linear filters commute, so with a linear cab the two orders match closely.
      CHECK(diff / a.size() < 1e-3, "EQ before cab equals EQ after cab for linear blocks");
    }
    {
      EngineCore core(kRate);
      CHECK(core.loadBlock(1, (tmp / "stereo.wav").string()).empty(), "load");
      const fs::path wav = tmp / "take.wav";
      CHECK(core.recorder().start(wav.string()).empty(), "start recording");
      const int frames = static_cast<int>(kRate); // 1 second
      for (int pos = 0; pos + 480 <= frames; pos += 480)
        core.process(input.data() + pos, L.data(), R.data(), 240), core.process(input.data() + pos + 240, L.data(), R.data(), 240);
      std::this_thread::sleep_for(std::chrono::milliseconds(50));
      const double secs = core.recorder().stop();
      std::printf("   recorded %.3f s, %llu dropped\n", secs, (unsigned long long)core.recorder().droppedFrames());
      CHECK(std::fabs(secs - 1.0) < 0.01, "recording length matches");
      CHECK(core.recorder().droppedFrames() == 0, "no frames dropped");
      std::ifstream f(wav, std::ios::binary | std::ios::ate);
      const auto size = static_cast<long long>(f.tellg());
      CHECK(size == 44 + static_cast<long long>(secs * kRate + 0.5) * 4, "WAV file size matches header");
      f.seekg(0);
      char riff[4];
      f.read(riff, 4);
      CHECK(std::string(riff, 4) == "RIFF", "valid WAV header");
      CHECK(!core.recorder().recording(), "stopped");
    }
  }

  std::printf("11) Metronome/drums, looper, backing track\n");
  {
    const int sec = static_cast<int>(kRate);
    std::vector<float> silence(sec * 4, 0.0f), L(sec * 4), R(sec * 4);
    auto run = [&](EngineCore& core, const std::vector<float>& in, int frames) {
      for (int pos = 0; pos + 240 <= frames; pos += 240)
        core.process(in.data() + pos, L.data() + pos, R.data() + pos, 240);
    };
    // --- Metronome: 120 bpm for 2 s = 4 clicks; the click is not recorded.
    {
      EngineCore core(kRate);
      core.jam().setBpm(120);
      core.jam().setPlaying(true);
      const fs::path wav = tmp / "click.wav";
      core.recorder().start(wav.string());
      run(core, silence, 2 * sec);
      core.recorder().stop();
      // A click = a loud sample with no loud sample in the previous 50 ms.
      int onsets = 0;
      int lastLoud = -100000;
      for (int i = 0; i < 2 * sec; ++i)
      {
        if (std::fabs(L[i]) > 0.05f)
        {
          if (i - lastLoud > static_cast<int>(0.05 * kRate))
            ++onsets;
          lastLoud = i;
        }
      }
      std::printf("   metronome 120 bpm, 2 s: %d clicks\n", onsets);
      CHECK(onsets == 4, "4 clicks in 2 seconds at 120 bpm");
      std::ifstream f(wav, std::ios::binary);
      std::vector<char> bytes((std::istreambuf_iterator<char>(f)), {});
      bool allZero = true;
      for (size_t i = 44; i < bytes.size(); ++i)
        allZero = allZero && bytes[i] == 0;
      CHECK(bytes.size() > 44 && allZero, "metronome click isn't in the recording");
    }
    // --- Drum loop sounds and is recorded.
    {
      EngineCore core(kRate);
      core.jam().setGroove(1);
      core.jam().setCountIn(false);
      core.jam().setPlaying(true);
      run(core, silence, sec);
      float peak = 0;
      for (int i = 0; i < sec; ++i)
        peak = std::max(peak, std::fabs(L[i]));
      CHECK(peak > 0.1f && peak <= 1.0f, "rock jam track plays");
    }
    // --- Looper: record 0.5 s, then it repeats; overdub; undo restores.
    {
      EngineCore core(kRate);
      core.setNormalize(false);
      auto& looper = core.looper();
      looper.prepare();
      const auto tone = sine(220.0, 0.3, sec * 4);
      looper.command(ampengine::Looper::Command::Press); // record
      run(core, tone, sec / 2);
      looper.command(ampengine::Looper::Command::Press); // play
      run(core, silence, sec); // input silent: what we hear is the loop
      CHECK(looper.state() == ampengine::Looper::State::Playing, "looper playing");
      CHECK(std::fabs(looper.lengthSeconds() - 0.5) < 0.01, "loop length 0.5 s");
      float peak = 0, diff = 0;
      for (int i = 0; i < sec / 2; ++i)
      {
        peak = std::max(peak, std::fabs(L[i]));
        diff = std::max(diff, std::fabs(L[i] - L[i + sec / 2]));
      }
      CHECK(peak > 0.2f && diff < 1e-5f, "loop repeats exactly");
      const float before = L[100];

      looper.command(ampengine::Looper::Command::Press); // overdub
      run(core, tone, sec / 2);
      looper.command(ampengine::Looper::Command::Press); // back to play
      run(core, silence, sec / 2);
      CHECK(looper.layers() == 2, "two layers");
      const float layered = L[100];
      CHECK(std::fabs(layered - before) > 0.01f, "overdub changes the loop");

      looper.command(ampengine::Looper::Command::Undo);
      run(core, silence, sec); // undo runs over a few blocks
      CHECK(std::fabs(L[100 + sec / 2] - before) < 1e-5f, "undo restores the first layer");
      CHECK(looper.layers() == 1 && !looper.canUndo(), "undo used up");

      looper.command(ampengine::Looper::Command::Clear);
      run(core, silence, 2400);
      CHECK(looper.state() == ampengine::Looper::State::Empty, "cleared");
    }
    // --- Looper snaps to whole bars when the metronome runs (120 bpm: 1 bar = 2 s).
    {
      EngineCore core(kRate);
      core.looper().prepare();
      core.jam().setBpm(120);
      core.jam().setVolume(0);
      core.jam().setPlaying(true);
      core.looper().command(ampengine::Looper::Command::Press);
      run(core, silence, static_cast<int>(1.7 * kRate));
      core.looper().command(ampengine::Looper::Command::Press);
      run(core, silence, 2400);
      std::printf("   looper with metronome: recorded 1.7 s -> loop %.2f s\n", core.looper().lengthSeconds());
      CHECK(std::fabs(core.looper().lengthSeconds() - 2.0) < 0.01, "loop snapped to one bar");
    }
    // --- Backing track: plays samples exactly, seeks, A-B loops, stops at the end.
    {
      const fs::path pcm = tmp / "track.pcm";
      {
        std::ofstream f(pcm, std::ios::binary);
        for (int i = 0; i < 2 * sec; ++i)
        {
          const int16_t l = static_cast<int16_t>((i % 1000) * 10), r = static_cast<int16_t>(-(i % 1000) * 10);
          f.write(reinterpret_cast<const char*>(&l), 2);
          f.write(reinterpret_cast<const char*>(&r), 2);
        }
      }
      EngineCore core(kRate);
      auto& track = core.track();
      CHECK(track.open(pcm.string()).empty(), "open track");
      CHECK(std::fabs(track.durationSeconds() - 2.0) < 1e-6, "duration 2 s");
      track.setVolume(1.0f);
      std::this_thread::sleep_for(std::chrono::milliseconds(30)); // let the reader queue audio
      track.setPlaying(true);
      run(core, silence, 4800);
      bool exact = true;
      for (int i = 0; i < 4800; ++i)
        exact = exact && std::fabs(L[i] - (i % 1000) * 10 / 32768.0f) < 1e-6f && std::fabs(R[i] + L[i]) < 1e-6f;
      CHECK(exact, "track samples play exactly, in stereo");

      track.seek(1.5);
      std::this_thread::sleep_for(std::chrono::milliseconds(30));
      run(core, silence, 2400);
      const int at = static_cast<int>(1.5 * kRate);
      CHECK(std::fabs(L[0] - (at % 1000) * 10 / 32768.0f) < 1e-6f, "seek lands on the right sample");

      track.setLoop(0.5, 0.6); // a 0.1 s loop
      std::this_thread::sleep_for(std::chrono::milliseconds(30));
      run(core, silence, sec);
      CHECK(track.positionSeconds() >= 0.5 && track.positionSeconds() <= 0.6 + 1e-3, "A-B loop keeps position inside the loop");
      CHECK(track.playing(), "still playing while looping");

      track.setLoop(0, 0);
      track.seek(1.9);
      std::this_thread::sleep_for(std::chrono::milliseconds(30));
      run(core, silence, sec);
      CHECK(!track.playing(), "stops at the end");
      track.close();
      CHECK(!track.loaded(), "closed");
    }
  }

  std::printf("12) Jam tracks: catalog, timing, bass follows the chords, every groove\n");
  {
    using ampengine::Jam;
    const std::string catalog = Jam::validateCatalog();
    if (!catalog.empty())
      std::printf("   catalog problem: %s\n", catalog.c_str());
    CHECK(catalog.empty(), "every groove pattern and progression is well formed");
    CHECK(Jam::grooveCount() >= 20, "at least 19 grooves + metronome");
    CHECK(Jam::chordName(9, 3, 0) == "A7" && Jam::chordName(9, 3, 1) == "D7" && Jam::chordName(9, 3, 8) == "E7",
          "12-bar blues in A: A7, D7 … E7");
    CHECK(Jam::chordName(4, 8, 1) == "C", "minor rock in E: bar 2 is C");

    const int sec = static_cast<int>(kRate);
    const int total = 30 * sec;
    std::vector<float> L(total), R(total);
    auto render = [&](Jam& jam, int frames) {
      std::fill(L.begin(), L.begin() + frames, 0.0f);
      std::fill(R.begin(), R.begin() + frames, 0.0f);
      for (int pos = 0; pos < frames; pos += 256)
        jam.render(L.data() + pos, R.data() + pos, std::min(256, frames - pos));
    };

    // --- Count-in, then bars move through the progression on time (120 bpm: 1 bar = 2 s).
    {
      Jam jam(kRate);
      jam.setGroove(1);
      jam.setBpm(120);
      jam.setProgression(3); // 12-bar blues
      jam.setPlaying(true);
      render(jam, sec);
      CHECK(jam.currentBar() == -1, "first bar is the count-in");
      render(jam, static_cast<int>(1.5 * sec)); // t = 2.5 s
      CHECK(jam.currentBar() == 0, "progression starts after one count-in bar");
      render(jam, 4 * sec); // t = 6.5 s
      CHECK(jam.currentBar() == 2, "bar 3 at 6.5 s");
      CHECK(std::fabs(jam.barSamples() - 2.0 * kRate) < 1.0, "bar length 2 s at 120 bpm");
    }

    // --- The bass plays the root of each bar's chord (12-bar blues in A).
    {
      Jam jam(kRate);
      jam.setGroove(1); // straight rock: roots in the first half of each bar
      jam.setBpm(120);
      jam.setKey(9);
      jam.setProgression(3);
      jam.setCountIn(false);
      jam.setHumanize(false);
      jam.setMix(0.0f, 1.0f, 0.0f); // bass only
      jam.setPlaying(true);
      render(jam, 18 * sec);
      auto pitchOfBar = [&](int bar) {
        const int from = bar * 2 * sec + sec / 10; // skip the pluck
        return ampengine::detectPitch(L.data() + from, sec / 2, kRate, 30.0f, 200.0f).hz;
      };
      const float a = pitchOfBar(0), d = pitchOfBar(1), e = pitchOfBar(8);
      std::printf("   bass: bar 1 %.1f Hz (A1 55.0), bar 2 %.1f Hz (D2 73.4), bar 9 %.1f Hz (E1 41.2)\n", a, d, e);
      CHECK(std::fabs(a - 55.0f) < 1.5f, "bar 1 bass is A");
      CHECK(std::fabs(d - 73.4f) < 2.0f, "bar 2 bass is D");
      CHECK(std::fabs(e - 41.2f) < 1.2f, "bar 9 bass is E");
    }

    // --- Fills: on request, and automatically every 4 bars.
    {
      Jam jam(kRate);
      jam.setGroove(2);
      jam.setBpm(120);
      jam.setCountIn(false);
      jam.setAutoFill(4);
      jam.setPlaying(true);
      render(jam, 8 * sec + sec / 2); // 4 bars and a bit: one auto fill (bar 4)
      CHECK(jam.fillsPlayed() == 1, "auto fill in bar 4");
      jam.fill();
      render(jam, 2 * sec);
      CHECK(jam.fillsPlayed() == 2, "requested fill plays");
    }

    // --- Every groove, verse and chorus, with fills: sounds, stays finite and within ±1.
    {
      bool ok = true;
      for (int g = 0; g < Jam::grooveCount(); ++g)
      {
        Jam jam(kRate);
        jam.setGroove(g);
        jam.setBpm(static_cast<float>(Jam::grooveBpm(g)));
        jam.setAutoFill(2);
        jam.setVolume(1.0f);
        jam.setMix(1.2f, 1.2f, 1.2f);
        jam.setPlaying(true);
        const int frames = static_cast<int>(6 * 4 * 60.0 / Jam::grooveBpm(g) * kRate); // 6 bars
        render(jam, frames / 2);
        float peak = 0;
        bool finite = true;
        for (int i = 0; i < frames / 2; ++i)
        {
          finite = finite && std::isfinite(L[i]) && std::isfinite(R[i]);
          peak = std::max(peak, std::max(std::fabs(L[i]), std::fabs(R[i])));
        }
        jam.setChorus(true);
        render(jam, frames / 2);
        for (int i = 0; i < frames / 2; ++i)
        {
          finite = finite && std::isfinite(L[i]) && std::isfinite(R[i]);
          peak = std::max(peak, std::max(std::fabs(L[i]), std::fabs(R[i])));
        }
        if (!finite || peak < 0.05f || peak > 1.0f)
        {
          std::printf("   groove %d (%s): peak %.3f finite %d\n", g, Jam::grooveName(g), peak, finite ? 1 : 0);
          ok = false;
        }
      }
      CHECK(ok, "all grooves play cleanly (verse, chorus, fills)");
    }

    // --- Stopping lets the band ring out, then goes silent.
    {
      Jam jam(kRate);
      jam.setGroove(13);
      jam.setCountIn(false);
      jam.setPlaying(true);
      render(jam, sec);
      jam.setPlaying(false);
      render(jam, 12 * sec); // a crash cymbal rings for several seconds
      CHECK(!jam.render(L.data(), R.data(), 256), "silent after stopping");
    }

    // --- Rough CPU cost: a groove with everything playing.
    {
      Jam jam(kRate);
      jam.setGroove(11);
      jam.setCountIn(false);
      jam.setChorus(true);
      jam.setPlaying(true);
      const auto t0 = std::chrono::steady_clock::now();
      render(jam, 20 * sec);
      const double used = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
      std::printf("   20 s of jam rendered in %.1f ms (%.2f%% of real time)\n", used * 1000, used / 20 * 100);
      CHECK(used < 1.0, "jam is cheap enough for real time");
    }
  }

  std::printf("13) Trainer listener: picks, timing, pitch; jam clock\n");
  {
    using ampengine::NoteListener;
    // A plucked string: harmonics that fade, a 2 ms attack and a short pick click.
    struct Pluck { double at; double hz; float amp; };
    const std::vector<Pluck> plucks = {
      {0.50, 82.41, 0.30f},  // low E
      {1.00, 110.00, 0.30f}, // A
      {1.30, 110.00, 0.25f}, // A again, while the first still rings
      {1.70, 196.00, 0.20f}, // G
      {2.10, 329.63, 0.15f}, // high E
      {2.50, 146.83, 0.04f}, // a soft D (about -30 dBFS)
    };
    const int total = static_cast<int>(3.2 * kRate);
    std::vector<float> guitar(total, 0.0f);
    std::mt19937 rng(7);
    std::uniform_real_distribution<float> uni(-1.0f, 1.0f);
    for (size_t k = 0; k < plucks.size(); ++k)
    {
      const Pluck& p = plucks[k];
      const int start = static_cast<int>(p.at * kRate);
      const int end = k + 1 < plucks.size() ? static_cast<int>(plucks[k + 1].at * kRate) : total; // a new pick stops the old note
      for (int i = start; i < end; ++i)
      {
        const double t = (i - start) / kRate;
        const double env = std::min(1.0, t / 0.002) * std::exp(-t / 0.6);
        double v = 0.0;
        for (int h = 1; h <= 6; ++h)
          v += std::sin(2.0 * M_PI * p.hz * h * t) * std::exp(-t * h * 1.5) / h;
        float click = t < 0.003 ? 0.3f * uni(rng) : 0.0f;
        guitar[i] += p.amp * static_cast<float>(env * v) + p.amp * click;
      }
    }
    for (auto& x : guitar)
      x += 0.0003f * uni(rng); // hiss

    NoteListener listener(kRate);
    listener.setActive(true);
    std::vector<ampengine::HeardNote> heard;
    for (int pos = 0; pos < total; pos += 192)
    {
      const int n = std::min(192, total - pos);
      listener.push(guitar.data() + pos, n, pos);
      if ((pos / 192) % 4 == 0) // poll about every 16 ms, like the app
        for (auto& h : listener.poll().notes)
          heard.push_back(h);
    }
    for (auto& h : listener.poll().notes)
      heard.push_back(h);

    std::printf("   heard %zu picks (played %zu)\n", heard.size(), plucks.size());
    CHECK(heard.size() == plucks.size(), "every pick heard once, re-pick of the same note included");
    bool timingOk = true, pitchOk = true;
    for (size_t k = 0; k < std::min(heard.size(), plucks.size()); ++k)
    {
      const double ms = (heard[k].frame / kRate - plucks[k].at) * 1000.0;
      const double cents = heard[k].hz > 0 ? 1200.0 * std::log2(heard[k].hz / plucks[k].hz) : 9999.0;
      std::printf("   pick %zu: %+5.1f ms, %7.2f Hz (%+.1f cents)\n", k + 1, ms, heard[k].hz, cents);
      timingOk = timingOk && std::fabs(ms) <= 6.0;
      pitchOk = pitchOk && std::fabs(cents) <= 25.0;
    }
    CHECK(timingOk, "picks timed within 6 ms");
    CHECK(pitchOk, "pitch of each pick within 25 cents");

    // A held note with vibrato and a little tremolo is one note (no pick scrape: a finger pluck).
    // Then a hammer-on to A: the string keeps ringing at a new pitch with no pick at all.
    {
      NoteListener held(kRate);
      held.setActive(true);
      std::vector<float> v(static_cast<size_t>(2.0 * kRate), 0.0f);
      double phase = 0.0;
      for (size_t i = static_cast<size_t>(0.2 * kRate); i < v.size(); ++i)
      {
        const double t = i / kRate - 0.2;
        const bool hammered = t >= 1.2;
        const double hz = (hammered ? 220.0 : 196.0) * std::pow(2.0, 0.3 / 12.0 * std::sin(2.0 * M_PI * 5.5 * t));
        phase += 2.0 * M_PI * hz / kRate;
        const double env = std::min(1.0, t / 0.004) * std::exp(-t / 1.5) * (1.0 + 0.2 * std::sin(2.0 * M_PI * 6.0 * t))
                           * (hammered ? 0.7 : 1.0);
        v[i] = 0.2f * static_cast<float>(env * (std::sin(phase) + 0.4 * std::sin(2 * phase)));
      }
      std::vector<ampengine::HeardNote> got;
      for (size_t pos = 0; pos < v.size(); pos += 192)
      {
        held.push(v.data() + pos, 192, static_cast<int64_t>(pos));
        const auto st = held.poll();
        for (auto& h : st.notes)
          got.push_back(h);
      }
      for (auto& h : held.poll().notes)
        got.push_back(h);
      for (auto& h : got)
        std::printf("   held, then hammer-on: %.3f s, %.2f Hz\n", h.frame / kRate, h.hz);
      CHECK(got.size() == 2 && std::fabs(got[0].frame / kRate - 0.2) < 0.01 && std::fabs(got[1].frame / kRate - 1.4) < 0.03
                && noteDistanceHz(got[1].hz, 220.0f) < 0.4f,
            "vibrato doesn't re-trigger; a hammer-on (no pick) is heard on time");
    }

    // Silence and hiss: no picks.
    NoteListener quiet(kRate);
    quiet.setActive(true);
    std::vector<float> hiss(kRate);
    for (auto& x : hiss)
      x = 0.0005f * uni(rng);
    quiet.push(hiss.data(), kRate, 0);
    CHECK(quiet.poll().notes.empty(), "hiss isn't a pick");

    // Wait mode: the pitch ringing now.
    NoteListener ring(kRate);
    ring.setActive(true);
    std::vector<float> a(kRate / 2);
    for (size_t i = 0; i < a.size(); ++i)
      a[i] = 0.2f * static_cast<float>(std::sin(2.0 * M_PI * 220.0 * i / kRate));
    ring.push(a.data(), static_cast<int>(a.size()), 0);
    const auto now = ring.poll();
    CHECK(std::fabs(now.hz - 220.0f) < 0.5f, "pitch ringing now");

    // Jam clock: bar 1 starts one count-in bar after play (120 bpm: 2 s), on the engine's frame clock.
    EngineCore core(kRate);
    core.jam().setGroove(1);
    core.jam().setBpm(120);
    core.jam().setPlaying(true);
    std::vector<float> in(4800, 0.0f), L(4800), R(4800);
    for (int k = 0; k < 30; ++k)
      core.process(in.data(), L.data(), R.data(), 4800); // 3 s
    const int64_t bar0 = core.jam().bar0Frame();
    std::printf("   bar 1 at frame %lld (expected %d)\n", static_cast<long long>(bar0), 2 * static_cast<int>(kRate));
    CHECK(bar0 == 2 * static_cast<int64_t>(kRate), "bar 1 lands exactly one count-in bar after play");
    CHECK(core.frames() == 30 * 4800, "engine frame clock counts every frame");
    // Restart while playing (the trainer's "slower"): a fresh count-in, then a new bar 1.
    const int64_t before = core.frames();
    core.jam().restart();
    for (int k = 0; k < 30; ++k)
      core.process(in.data(), L.data(), R.data(), 4800);
    CHECK(core.jam().bar0Frame() == before + 2 * static_cast<int64_t>(kRate), "restart: new count-in, new bar 1");
  }

  fs::remove_all(tmp);
  if (gFailures == 0)
    std::printf("\nALL TESTS PASSED\n");
  else
    std::printf("\n%d CHECK(S) FAILED\n", gFailures);
  return gFailures == 0 ? 0 : 1;
}
