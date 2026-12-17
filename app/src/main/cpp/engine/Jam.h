#pragma once

// Jam tracks: a drummer, a bass player and a keys player that follow a chord progression,
// plus a plain metronome. Everything is synthesized (no samples).
//
// Think of it as a tiny band reading sheet music: each "groove" is one bar of drum, bass
// and keys parts written on a grid of 16th notes (16 steps) or triplet 8ths (12 steps, for
// 12/8 blues and shuffles). The bass and keys read the chord of the current bar from the
// chosen progression and key. Fills, a chorus section, a count-in and small human timing
// and velocity changes keep it from sounding like a loop.
//
// Real-time safe: render() never allocates or locks. Controls can be set from any thread.

#include <atomic>
#include <cstdint>
#include <string>

namespace ampengine
{

/** State-variable filter (Cytomic/TPT), used for drums, cymbals and bass. */
struct Svf
{
  float k = 1, a1 = 0, a2 = 0, a3 = 0, ic1 = 0, ic2 = 0;
  void set(double sampleRate, double freq, double q);
  inline void run(float x, float& lp, float& bp, float& hp)
  {
    const float v3 = x - ic2;
    const float v1 = a1 * ic1 + a2 * v3;
    const float v2 = ic2 + a2 * ic1 + a3 * v3;
    ic1 = 2 * v1 - ic1;
    ic2 = 2 * v2 - ic2;
    lp = v2;
    bp = v1;
    hp = x - k * v1 - v2;
  }
};

/** A simple attack/decay/release envelope for the bass and keys. */
struct NoteEnv
{
  float amp = 0, target = 0, decay = 1, attack = 0.1f, release = 0.99f;
  bool gate = false;
  int shortLeft = -1; // samples until an automatic note-off (-1 = hold)
  inline float tick()
  {
    if (gate)
    {
      target *= decay;
      amp += (target - amp) * attack;
      if (shortLeft > 0 && --shortLeft == 0)
        gate = false;
    }
    else
      amp *= release;
    return amp;
  }
};

class Jam
{
public:
  explicit Jam(double sampleRate);

  // ---- Catalog (static data, for the app's menus)
  static int grooveCount(); // index 0 is the plain metronome
  static int grooveGroup(int groove); // 0 metronome, 1 rock & metal, 2 blues, 3 funk & pop, 4 country & reggae
  static const char* groupName(int group);
  static const char* grooveName(int groove);
  static int grooveBpm(int groove); // suggested tempo
  static int grooveProgression(int groove); // suggested progression
  static int progressionCount(); // index 0 = "match the groove"
  static const char* progressionName(int prog);
  static int progressionBars(int prog);
  static const char* keyName(int key); // 0 = C … 11 = B
  /** Chord of bar [bar] (wraps) of progression [prog] in [key], e.g. "A7". Empty for "match". */
  static std::string chordName(int key, int prog, int bar);
  /** Checks every hand-written pattern (lengths, symbols). Empty string = all good. */
  static std::string validateCatalog();

  // ---- Controls (any thread)
  void setPlaying(bool playing) { mPlaying.store(playing); }
  /** Start again from the top (count-in, bar 1) on the next block, even if already playing. */
  void restart() { mRestart.store(true); }
  bool playing() const { return mPlaying.load(); }
  void setBpm(float bpm);
  float bpm() const { return mBpm.load(); }
  void setGroove(int groove);
  int groove() const { return mGroove.load(); }
  void setBeatsPerBar(int beats); // metronome only (grooves are 4 beats)
  void setKey(int key) { mKey.store(((key % 12) + 12) % 12); }
  void setProgression(int prog);
  /** Verse (false) or chorus (true). Switching plays a fill, then a crash on the next bar. */
  void setChorus(bool chorus);
  /** Play a fill: this bar if there's still time, otherwise the next one. */
  void fill() { mFillRequest.store(true); }
  void setAutoFill(int everyBars) { mAutoFill.store(everyBars < 0 ? 0 : everyBars); }
  void setCountIn(bool on) { mCountIn.store(on); }
  void setHumanize(bool on) { mHumanize.store(on); }
  void setVolume(float v); // master, 0..2
  void setMix(float drums, float bass, float keys); // each 0..1.5

  // ---- Status (any thread)
  /** Current beat (0-based) for the UI's lights; -1 when stopped. */
  int currentBeat() const { return mPlaying.load() ? mBeatShown.load() : -1; }
  /** Bar within the progression (0-based); -1 while counting in, stopped, or metronome. */
  int currentBar() const { return mPlaying.load() ? mBarShown.load() : -1; }
  /** Name of the chord playing now ("" when none). */
  std::string currentChord() const;
  /** Fills played since start (for tests). */
  int fillsPlayed() const { return mFillsPlayed.load(); }

  /** Engine frame where bar 1 (after any count-in) began; -1 until it has. The trainer's clock. */
  int64_t bar0Frame() const { return mBar0Frame.load(); }

  // ---- Audio thread only
  /** The engine frame of the next sample render() makes. */
  void setClock(int64_t frame) { mClock = frame; }
  /** True while the plain metronome is what's playing (its click isn't recorded). */
  bool clickMode() const;
  /** One bar in samples at the current tempo (the looper snaps to whole bars). */
  double barSamples() const;
  /** Adds the jam into left/right. Returns true if anything sounded. */
  bool render(float* left, float* right, int numFrames);

private:
  void start();
  void nextBar();
  void updateGrid();
  void startStep(int step);
  double stepTime(int step) const;
  bool voicesActive() const;
  float noise();
  float random01();

  void hitKick(float v);
  void hitSnare(float v);
  void hitRim(float v);
  void hitTom(char which, float v);
  void hitHat(float v, bool open);
  void hitRide(float v, bool bell);
  void hitCrash(float v);
  void hitClick(bool accent);
  void bassStep(char symbol, float v);
  void keysStep(char symbol, float v);
  int effectiveProgression() const;
  int bassMidi(int bar, int interval) const;

  const double mSampleRate;
  const float mInvRate;

  std::atomic<bool> mPlaying{false};
  std::atomic<bool> mRestart{false};
  std::atomic<float> mBpm{100.0f};
  std::atomic<int> mGroove{0};
  std::atomic<int> mBeatsPerBar{4};
  std::atomic<int> mKey{4}; // E
  std::atomic<int> mProgression{0}; // match the groove
  std::atomic<bool> mChorus{false};
  std::atomic<bool> mFillRequest{false};
  std::atomic<int> mAutoFill{0};
  std::atomic<bool> mCountIn{true};
  std::atomic<bool> mHumanize{true};
  std::atomic<float> mVolume{0.7f};
  std::atomic<float> mDrumMix{1.0f}, mBassMix{0.9f}, mKeysMix{0.6f};
  std::atomic<int> mBeatShown{0};
  std::atomic<int> mBarShown{-1};
  std::atomic<int> mFillsPlayed{0};
  std::atomic<int64_t> mBar0Frame{-1};
  int64_t mClock = 0;

  // ---- Audio-thread state
  bool mWasPlaying = false;
  int mRunning = -1; // groove being played (-1 = none)
  int mSteps = 16; // steps per bar
  int mStepsPerBeat = 4;
  double mSps = 1; // samples per step
  float mSwing = 0;
  double mBarPos = 0; // samples since the bar started
  int mStep = 0; // next step to play
  int mBar = 0; // bars since start (-1 = count-in)
  bool mChorusNow = false;
  bool mFillThisBar = false, mFillNextBar = false;
  const char* mFill = nullptr;
  bool mCrashNext = false;
  float mJitter[16] = {};
  uint32_t mSeed = 0x2545F491u;

  // Drums
  float mKickAmp = 0, mKickDecay = 1, mKickPitch = 0, mKickPhase = 0, mKickClick = 0;
  float mSnareAmp = 0, mSnareDecay = 1, mSnareTone = 0, mSnarePh1 = 0, mSnarePh2 = 0;
  Svf mSnareBp;
  float mRimAmp = 0, mRimPhase = 0;
  float mTomAmp = 0, mTomPitch = 0, mTomBase = 100, mTomPhase = 0;
  float mMetal[6] = {};
  float mHatAmp = 0, mHatDecay = 1;
  Svf mHatBp, mHatHp;
  float mRideAmp = 0, mBellAmp = 0, mBellPh1 = 0, mBellPh2 = 0;
  Svf mRideBp;
  float mCrashAmp = 0;
  Svf mCrashHp;
  float mClickAmp = 0, mClickPhase = 0, mClickFreq = 1000;
  float mLastNoise = 0;
  // Precomputed per-sample decay factors
  float mKickPitchDecay = 1, mKickClickDecay = 1, mSnareToneDecay = 1, mRimDecay = 1, mTomDecay = 1,
        mTomPitchDecay = 1, mRideDecay = 1, mBellDecay = 1, mCrashDecay = 1, mClickDecay = 1;

  // Bass
  NoteEnv mBass;
  float mBassFreq = 55, mBassPhase = 0, mBassBright = 0, mBassBrightDecay = 1;
  int mBassMidi = 28;
  Svf mBassLp;
  int mBassFilterTick = 0;

  // Keys (up to 4 notes)
  NoteEnv mKeys;
  int mKeysVoices = 0;
  float mKeysFreq[4] = {}, mKeysPhase[4] = {}, mKeysBright = 0, mKeysBrightDecay = 1;
};

} // namespace ampengine
