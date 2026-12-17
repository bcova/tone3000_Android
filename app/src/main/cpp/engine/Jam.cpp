#include "Jam.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace ampengine
{

namespace
{

constexpr float kTwoPi = 6.28318530718f;

// ---------------------------------------------------------------------------------------------
// Pattern symbols (one character per step):
//   kick   X accent, x normal, o ghost, f hi-hat foot "chick", . rest
//   snare  X x o as above, k cross-stick (rim click), . rest
//   cymbal X x o closed hi-hat, O open hi-hat, R r ride, b ride bell, C crash, . rest
//   bass   R r root, 3 third, 4 fourth, 5 fifth, 6 sixth, 7 seventh, 8 octave,
//          a approach note into the next bar's chord, x muted "dead" note,
//          - keep holding, . let go
//   keys   X chord (rings), s short stab, - keep holding, . let go
//   fill   _ groove keeps playing, X x o snare, h m l high/mid/floor tom, K kick, . rest
// An empty cymbal or keys string means that part doesn't play.
// ---------------------------------------------------------------------------------------------

struct GrooveDef
{
  int group;
  const char* name;
  int steps; // 16 = 16th notes, 12 = triplet 8ths
  float swing; // 0..0.6 of a step, delays the off 16ths (16-step grooves only)
  int bpm; // suggested tempo
  int progression; // suggested progression
  const char* kick;
  const char* snare;
  const char* cymbal;
  const char* bass;
  const char* keys;
  const char* fill1;
  const char* fill2;
  const char* chorusCymbal; // nullptr = hi-hats move to the ride
};

// Fills (16 steps)
constexpr const char* F16_TOMS = "____________xhml";
constexpr const char* F16_SNARE = "____________xxXX";
constexpr const char* F16_HALF = "________xxhhmmll";
constexpr const char* F16_SIMPLE = "____________X.XX";
constexpr const char* F16_METAL = "________hhmmllXX";
constexpr const char* F16_REGGAE = "____________h.ml";
// Fills (12 steps)
constexpr const char* F12_TRIP = "_________xml";
constexpr const char* F12_HALF = "______xxxhml";
constexpr const char* F12_SWING = "_________oxX";

const GrooveDef kGrooves[] = {
  // 0: the plain metronome (patterns unused)
  {0, "Click", 16, 0, 100, 1, "", "", "", "", "", "", "", nullptr},

  // ---- Rock & Metal
  {1, "Straight rock", 16, 0.0f, 110, 7, //
   "X.......X.X.....", "....X.......X...", "X.x.X.x.X.x.X.x.", "R-r-r-r-R-r-r-a-", "X---------------",
   F16_TOMS, F16_SIMPLE, nullptr},
  {1, "Driving rock", 16, 0.0f, 140, 8, //
   "X.x...x.X.x...x.", "....X.......X...", "X.x.X.x.X.x.X.x.", "R-r-r-r-r-r-r-r-", "X-------X-------",
   F16_HALF, F16_TOMS, nullptr},
  {1, "Half-time rock", 16, 0.0f, 140, 8, //
   "X.....x...X.x...", "........X.......", "X.x.X.x.X.x.X.x.", "R-------r---5-a-", "X---------------",
   F16_TOMS, F16_SNARE, nullptr},
  {1, "Four on the floor", 16, 0.0f, 120, 5, //
   "X...X...X...X...", "....X.......X...", "x.O.x.O.x.O.x.O.", "R-r-r-r-R-r-8-r-", "X---X---X---X---",
   F16_SNARE, F16_TOMS, nullptr},
  {1, "Double-kick metal", 16, 0.0f, 150, 9, //
   "xxxxxxxxxxxxxxxx", "....X.......X...", "R...R...R...R...", "R-r-r-r-R-r-r-r-", "",
   F16_METAL, F16_HALF, "b...b...b...b..."},
  {1, "Thrash", 16, 0.0f, 190, 2, //
   "X...x...X...x...", "..X...X...X...X.", "X...x...X...x...", "R-r-r-r-R-r-r-r-", "",
   F16_HALF, F16_METAL, nullptr},
  {1, "Breakdown", 16, 0.0f, 120, 2, //
   "X..X..X...X..X..", "........X.......", "O...O...O...O...", "R-.r-.r-..r-.r-.", "",
   F16_METAL, F16_TOMS, "C.......C......."},

  // ---- Blues & Shuffle (12-step triplet grid: beats on steps 0, 3, 6, 9)
  {2, "Slow 12/8 blues", 12, 0.0f, 60, 3, //
   "X....oX.....", "...X.....X..", "XooXooXooXoo", "R--3--5--6--", "X-----------", F12_TRIP, F12_HALF, nullptr},
  {2, "Texas shuffle", 12, 0.0f, 120, 3, //
   "X..X..X..X..", "..oX.o..oX.o", "X.xX.xX.xX.x", "R-35-67-65-3", "...s.....s..", F12_TRIP, F12_SWING, nullptr},
  {2, "Jazz swing", 12, 0.0f, 130, 3, //
   "o..f..o..f..", "........o...", "R..r.rR..r.r", "R--3--5--a--", "..s.....s...", F12_SWING, F12_TRIP, nullptr},

  // ---- Funk & Pop
  {3, "Tight funk", 16, 0.08f, 100, 10, //
   "X..x..x...X..x..", "....X.......X...", "XoxoXoxoXoxoXoOx", "R..x8.rx..r7.85.", "..s..s....s..s..",
   F16_SNARE, F16_TOMS, nullptr},
  {3, "Ghost-note groove", 16, 0.15f, 92, 10, //
   "X......x..X.....", "..o.X..o.oo.X..o", "XoxoXoxoXoxoXoxo", "R-....r-8-r-.5r-", "X-------......s.",
   F16_SNARE, F16_SIMPLE, nullptr},
  {3, "Pop rock", 16, 0.0f, 105, 5, //
   "X.....x.X.x.....", "....X.......X...", "X.x.X.x.X.x.X.x.", "R-r-r-r-R-r-5-a-", "X---X---X---X---",
   F16_SIMPLE, F16_TOMS, nullptr},
  {3, "Ballad", 16, 0.0f, 72, 6, //
   "X.........x.....", "....k.......k...", "x.o.x.o.x.o.x.o.", "R-------5-------", "X-------X-------",
   F16_SIMPLE, F16_TOMS, nullptr},
  {3, "Disco", 16, 0.0f, 118, 10, //
   "X...X...X...X...", "....X.......X...", "XxOxXxOxXxOxXxOx", "R-8-r-8-r-8-r-8-", "..s...s...s...s.",
   F16_SNARE, F16_HALF, nullptr},

  // ---- Country & Reggae
  {4, "Train beat", 16, 0.0f, 150, 11, //
   "X.......X.......", "ooxoXoxoooxoXoxo", "", "R---5---R---5---", "....s.......s...", F16_SNARE, F16_TOMS,
   "x.x.x.x.x.x.x.x."},
  {4, "Two-step", 16, 0.0f, 120, 11, //
   "X.......X.......", "....X.......X...", "x.x.x.x.x.x.x.x.", "R---5---r---5-a-", "..s...s...s...s.",
   F16_SIMPLE, F16_TOMS, nullptr},
  {4, "One-drop reggae", 16, 0.3f, 75, 12, //
   "........X.......", "........k.......", "x.x.x.x.x.x.x.x.", "..R-r.5-R-....5-", "....s.......s...",
   F16_REGGAE, F16_SIMPLE, nullptr},
  {4, "Rockers reggae", 16, 0.2f, 80, 12, //
   "X...X...X...X...", "....k.......k...", "xoxoxoxoxoxoxoxo", "R-.rR-.r5-.58-7-", "..s...s...s...s.",
   F16_REGGAE, F16_SNARE, nullptr},
};
constexpr int kGrooveCount = static_cast<int>(sizeof(kGrooves) / sizeof(kGrooves[0]));

const char* const kGroups[] = {"Metronome", "Rock & Metal", "Blues & Shuffle", "Funk & Pop", "Country & Reggae"};

// Chord qualities: M major, m minor, 7 dominant 7th, n minor 7th, j major 7th
struct ChordDef
{
  int root; // semitones above the key
  char quality;
};

struct ProgressionDef
{
  const char* name;
  int bars;
  ChordDef chords[12];
};

const ProgressionDef kProgressions[] = {
  {"Match the groove", 1, {{0, 'M'}}},
  {"One chord (major)", 1, {{0, 'M'}}},
  {"One chord (minor)", 1, {{0, 'm'}}},
  {"12-bar blues", 12, {{0, '7'}, {5, '7'}, {0, '7'}, {0, '7'}, {5, '7'}, {5, '7'}, {0, '7'}, {0, '7'}, {7, '7'}, {5, '7'}, {0, '7'}, {7, '7'}}},
  {"Minor blues", 12, {{0, 'n'}, {5, 'n'}, {0, 'n'}, {0, 'n'}, {5, 'n'}, {5, 'n'}, {0, 'n'}, {0, 'n'}, {8, '7'}, {7, '7'}, {0, 'n'}, {7, '7'}}},
  {"Pop  I–V–vi–IV", 4, {{0, 'M'}, {7, 'M'}, {9, 'm'}, {5, 'M'}}},
  {"50s  I–vi–IV–V", 4, {{0, 'M'}, {9, 'm'}, {5, 'M'}, {7, 'M'}}},
  {"Classic rock  I–♭VII–IV–I", 4, {{0, 'M'}, {10, 'M'}, {5, 'M'}, {0, 'M'}}},
  {"Minor rock  i–♭VI–♭III–♭VII", 4, {{0, 'm'}, {8, 'M'}, {3, 'M'}, {10, 'M'}}},
  {"Metal  i–♭VI–♭VII–i", 4, {{0, 'm'}, {8, 'M'}, {10, 'M'}, {0, 'm'}}},
  {"Funk  i7–IV7", 4, {{0, 'n'}, {0, 'n'}, {5, '7'}, {5, '7'}}},
  {"Country  I–IV–I–V", 4, {{0, 'M'}, {5, 'M'}, {0, 'M'}, {7, 'M'}}},
  {"Reggae  I–IV", 2, {{0, 'M'}, {5, 'M'}}},
  {"Jazz  ii–V–I", 4, {{2, 'n'}, {7, '7'}, {0, 'j'}, {0, 'j'}}},
};
constexpr int kProgressionCount = static_cast<int>(sizeof(kProgressions) / sizeof(kProgressions[0]));

const char* const kKeys[] = {"C", "C#", "D", "E♭", "E", "F", "F#", "G", "A♭", "A", "B♭", "B"};

const GrooveDef& grooveDef(int i) { return kGrooves[std::clamp(i, 0, kGrooveCount - 1)]; }

const ChordDef& chordAt(int prog, int bar)
{
  const ProgressionDef& p = kProgressions[std::clamp(prog, 0, kProgressionCount - 1)];
  return p.chords[((bar % p.bars) + p.bars) % p.bars];
}

// Semitones of chord tones for a quality: third, fifth, seventh.
int thirdOf(char q) { return (q == 'm' || q == 'n') ? 3 : 4; }
int seventhOf(char q) { return q == 'j' ? 11 : 10; }

float velocity(char c)
{
  switch (c)
  {
    case 'X': case 'R': case 'C': case 'K': return 1.0f;
    case 'o': return 0.32f;
    case '.': case '-': case '_': case 0: return 0.0f;
    default: return 0.78f;
  }
}

inline float softClip(float x)
{
  constexpr float knee = 0.7f;
  if (x > knee)
    return knee + (1.0f - knee) * std::tanh((x - knee) / (1.0f - knee));
  if (x < -knee)
    return -knee - (1.0f - knee) * std::tanh((-x - knee) / (1.0f - knee));
  return x;
}

inline float midiToHz(int midi) { return 440.0f * std::pow(2.0f, (midi - 69) / 12.0f); }

} // namespace

// ---- Svf
void Svf::set(double sampleRate, double freq, double q)
{
  freq = std::clamp(freq, 10.0, sampleRate * 0.45);
  const double g = std::tan(M_PI * freq / sampleRate);
  k = static_cast<float>(1.0 / q);
  const double A1 = 1.0 / (1.0 + g * (g + k));
  a1 = static_cast<float>(A1);
  a2 = static_cast<float>(g * A1);
  a3 = static_cast<float>(g * g * A1);
}

// ---- Catalog
int Jam::grooveCount() { return kGrooveCount; }
int Jam::grooveGroup(int g) { return grooveDef(g).group; }
const char* Jam::groupName(int group) { return kGroups[std::clamp(group, 0, 4)]; }
const char* Jam::grooveName(int g) { return grooveDef(g).name; }
int Jam::grooveBpm(int g) { return grooveDef(g).bpm; }
int Jam::grooveProgression(int g) { return grooveDef(g).progression; }
int Jam::progressionCount() { return kProgressionCount; }
const char* Jam::progressionName(int p) { return kProgressions[std::clamp(p, 0, kProgressionCount - 1)].name; }
int Jam::progressionBars(int p) { return kProgressions[std::clamp(p, 0, kProgressionCount - 1)].bars; }
const char* Jam::keyName(int key) { return kKeys[((key % 12) + 12) % 12]; }

std::string Jam::chordName(int key, int prog, int bar)
{
  if (prog <= 0 || prog >= kProgressionCount)
    return "";
  const ChordDef& c = chordAt(prog, bar);
  std::string name = keyName(key + c.root);
  switch (c.quality)
  {
    case 'm': name += "m"; break;
    case '7': name += "7"; break;
    case 'n': name += "m7"; break;
    case 'j': name += "maj7"; break;
    default: break;
  }
  return name;
}

std::string Jam::validateCatalog()
{
  auto check = [](const GrooveDef& g, const char* part, const char* s, const char* allowed, bool mayBeEmpty) -> std::string {
    if (s == nullptr)
      return std::string(g.name) + ": " + part + " missing";
    const size_t len = std::strlen(s);
    if (len == 0 && mayBeEmpty)
      return "";
    if (static_cast<int>(len) != g.steps)
      return std::string(g.name) + ": " + part + " has " + std::to_string(len) + " steps, needs " + std::to_string(g.steps);
    for (size_t i = 0; i < len; ++i)
      if (std::strchr(allowed, s[i]) == nullptr)
        return std::string(g.name) + ": " + part + " has unknown symbol '" + s[i] + "'";
    return "";
  };
  for (int i = 1; i < kGrooveCount; ++i)
  {
    const GrooveDef& g = kGrooves[i];
    if (g.steps != 16 && g.steps != 12)
      return std::string(g.name) + ": steps must be 16 or 12";
    if (g.group < 1 || g.group > 4)
      return std::string(g.name) + ": bad group";
    if (g.progression < 1 || g.progression >= kProgressionCount)
      return std::string(g.name) + ": bad progression";
    for (auto r : {check(g, "kick", g.kick, "Xxof.", false), check(g, "snare", g.snare, "Xxok.", false),
                   check(g, "cymbal", g.cymbal, "XxoORrbC.", true), check(g, "bass", g.bass, "Rr345678ax-.", false),
                   check(g, "keys", g.keys, "Xs-.", true), check(g, "fill1", g.fill1, "_Xxohml.K", false),
                   check(g, "fill2", g.fill2, "_Xxohml.K", false)})
      if (!r.empty())
        return r;
    if (g.chorusCymbal)
      if (auto r = check(g, "chorus cymbal", g.chorusCymbal, "XxoORrbC.", false); !r.empty())
        return r;
    // Patterns must start with a note (bass) so each bar begins on its chord.
    if (g.bass[0] == '-')
      return std::string(g.name) + ": bass can't start with '-'";
  }
  for (int p = 1; p < kProgressionCount; ++p)
  {
    const ProgressionDef& d = kProgressions[p];
    if (d.bars < 1 || d.bars > 12)
      return std::string(d.name) + ": bad length";
    for (int b = 0; b < d.bars; ++b)
      if (std::strchr("Mm7nj", d.chords[b].quality) == nullptr || d.chords[b].root < 0 || d.chords[b].root > 11)
        return std::string(d.name) + ": bad chord";
  }
  return "";
}

// ---- Setup and controls
Jam::Jam(double sampleRate)
: mSampleRate(sampleRate)
, mInvRate(static_cast<float>(1.0 / sampleRate))
{
  const auto decay = [&](double seconds) { return static_cast<float>(std::exp(-1.0 / (seconds * sampleRate))); };
  mKickPitchDecay = decay(0.028);
  mKickClickDecay = decay(0.0025);
  mSnareToneDecay = decay(0.045);
  mRimDecay = decay(0.012);
  mTomDecay = decay(0.32);
  mTomPitchDecay = decay(0.07);
  mRideDecay = decay(0.9);
  mBellDecay = decay(0.45);
  mCrashDecay = decay(1.1);
  mClickDecay = decay(0.015);
  mBassBrightDecay = decay(0.14);
  mKeysBrightDecay = decay(0.25);
  mSnareBp.set(sampleRate, 3800, 0.6);
  mHatBp.set(sampleRate, 9500, 1.2);
  mHatHp.set(sampleRate, 7000, 0.7);
  mRideBp.set(sampleRate, 5200, 1.0);
  mCrashHp.set(sampleRate, 4500, 0.7);
  mBassLp.set(sampleRate, 800, 0.8);
  mBass.attack = 1.0f - decay(0.003);
  mBass.release = decay(0.03);
  mKeys.attack = 1.0f - decay(0.004);
  mKeys.release = decay(0.07);
}

void Jam::setBpm(float bpm) { mBpm.store(std::clamp(bpm, 30.0f, 300.0f)); }
void Jam::setGroove(int g) { mGroove.store(std::clamp(g, 0, kGrooveCount - 1)); }
void Jam::setBeatsPerBar(int beats) { mBeatsPerBar.store(std::clamp(beats, 1, 12)); }
void Jam::setProgression(int p) { mProgression.store(std::clamp(p, 0, kProgressionCount - 1)); }
void Jam::setVolume(float v) { mVolume.store(std::clamp(v, 0.0f, 2.0f)); }

void Jam::setChorus(bool chorus)
{
  if (mChorus.exchange(chorus) != chorus && mPlaying.load())
    mFillRequest.store(true); // a drummer fills into the new section
}

void Jam::setMix(float drums, float bass, float keys)
{
  mDrumMix.store(std::clamp(drums, 0.0f, 1.5f));
  mBassMix.store(std::clamp(bass, 0.0f, 1.5f));
  mKeysMix.store(std::clamp(keys, 0.0f, 1.5f));
}

int Jam::effectiveProgression() const
{
  const int p = mProgression.load(std::memory_order_relaxed);
  return p > 0 ? p : grooveDef(mGroove.load(std::memory_order_relaxed)).progression;
}

std::string Jam::currentChord() const
{
  const int bar = currentBar();
  if (bar < 0 || mGroove.load() == 0)
    return "";
  return chordName(mKey.load(), effectiveProgression(), bar);
}

bool Jam::clickMode() const { return (mRunning >= 0 ? mRunning : mGroove.load(std::memory_order_relaxed)) == 0; }

double Jam::barSamples() const
{
  const int beats = clickMode() ? mBeatsPerBar.load(std::memory_order_relaxed) : 4;
  return beats * 60.0 / mBpm.load(std::memory_order_relaxed) * mSampleRate;
}

float Jam::noise()
{
  mSeed = mSeed * 1664525u + 1013904223u;
  return static_cast<float>(static_cast<int32_t>(mSeed)) / 2147483648.0f;
}

float Jam::random01() { return 0.5f * (noise() + 1.0f); }

// ---- Timing
void Jam::updateGrid()
{
  const double beat = 60.0 / mBpm.load(std::memory_order_relaxed) * mSampleRate;
  if (mRunning == 0)
  {
    mStepsPerBeat = 4;
    mSteps = mBeatsPerBar.load(std::memory_order_relaxed) * 4;
    mSwing = 0;
  }
  else
  {
    const GrooveDef& g = grooveDef(mRunning);
    mSteps = g.steps;
    mStepsPerBeat = g.steps == 12 ? 3 : 4;
    mSwing = g.swing;
  }
  mSps = beat / mStepsPerBeat;
}

double Jam::stepTime(int step) const
{
  double t = step * mSps + mJitter[step & 15];
  if (mSteps == 16 && (step & 1))
    t += mSwing * mSps; // swing: every other 16th comes a little late
  return t;
}

void Jam::start()
{
  mWasPlaying = true;
  mRunning = -1;
  mBarPos = 0;
  mFillThisBar = mFillNextBar = false;
  mFillRequest.store(false);
  mFillsPlayed.store(0);
  mBar0Frame.store(-1);
  const bool countIn = mCountIn.load() && mGroove.load() != 0;
  mBar = countIn ? -2 : -1; // nextBar() moves to the first bar
  mChorusNow = mChorus.load();
  nextBar();
}

void Jam::nextBar()
{
  ++mBar;
  mStep = 0;
  mRunning = mGroove.load(std::memory_order_relaxed); // groove changes land on the bar line
  updateGrid();
  if (mBar == 0)
  {
    mCrashNext = mRunning != 0; // the band comes in with a crash
    mBar0Frame.store(mClock, std::memory_order_relaxed);
  }
  if (mFillThisBar)
    mCrashNext = true; // ... and after every fill
  mFillThisBar = false;
  if (mFillNextBar && mBar >= 0)
  {
    mFillThisBar = true;
    mFillNextBar = false;
  }
  const int every = mAutoFill.load(std::memory_order_relaxed);
  if (every > 0 && mBar >= 0 && (mBar + 1) % every == 0)
    mFillThisBar = true;
  const bool chorus = mChorus.load(std::memory_order_relaxed);
  if (chorus != mChorusNow)
  {
    mChorusNow = chorus;
    mCrashNext = true;
  }
  if (mRunning > 0)
    mFill = random01() < 0.5f ? grooveDef(mRunning).fill1 : grooveDef(mRunning).fill2;
  if (mFillThisBar)
    mFillsPlayed.fetch_add(1);

  // Human feel: each step lands up to ±3.5 ms off the grid (never the downbeat).
  const bool human = mHumanize.load(std::memory_order_relaxed) && mRunning > 0;
  const float spread = static_cast<float>(0.0035 * mSampleRate);
  for (int i = 0; i < 16; ++i)
    mJitter[i] = (human && i > 0) ? spread * noise() : 0.0f;
}

bool Jam::render(float* left, float* right, int numFrames)
{
  const bool playing = mPlaying.load(std::memory_order_relaxed);
  if (!playing)
  {
    if (mWasPlaying)
    {
      mWasPlaying = false;
      mBass.gate = mKeys.gate = false; // let the band ring out
    }
    if (!voicesActive())
    {
      mRunning = -1;
      mBarShown.store(-1, std::memory_order_relaxed);
      return false;
    }
  }
  else if (!mWasPlaying || mRestart.exchange(false))
    start();
  if (!playing)
    mRestart.store(false);

  if (playing)
    updateGrid(); // follows tempo changes

  const float vol = mVolume.load(std::memory_order_relaxed);
  const float drumMix = mDrumMix.load(std::memory_order_relaxed) * vol;
  const float bassMix = mBassMix.load(std::memory_order_relaxed) * vol;
  const float keysMix = mKeysMix.load(std::memory_order_relaxed) * vol;

  for (int i = 0; i < numFrames; ++i)
  {
    if (playing)
    {
      if (mBarPos >= mSteps * mSps)
      {
        mBarPos -= mSteps * mSps;
        nextBar();
      }
      while (mStep < mSteps && mBarPos >= stepTime(mStep))
        startStep(mStep++);
      mBarPos += 1.0;
    }
    ++mClock;

    const float nz = noise();
    float drums = 0.0f, cymbals = 0.0f;

    // Kick: a sine "thump" whose pitch falls fast, plus a short beater click.
    if (mKickAmp > 1e-4f)
    {
      const float f = 46.0f + 115.0f * mKickPitch;
      mKickPitch *= mKickPitchDecay;
      mKickPhase += f * mInvRate;
      if (mKickPhase >= 1.0f)
        mKickPhase -= 1.0f;
      const float body = std::sin(kTwoPi * mKickPhase);
      drums += mKickAmp * (1.2f * body / (1.0f + 0.4f * std::fabs(body))) + mKickClick * (nz - mLastNoise) * 0.35f;
      mKickAmp *= mKickDecay;
      mKickClick *= mKickClickDecay;
    }
    // Snare: two drum-head tones and band-passed noise for the wires.
    if (mSnareAmp > 1e-4f || mSnareTone > 1e-4f)
    {
      mSnarePh1 += 185.0f * mInvRate;
      mSnarePh2 += 330.0f * mInvRate;
      if (mSnarePh1 >= 1.0f)
        mSnarePh1 -= 1.0f;
      if (mSnarePh2 >= 1.0f)
        mSnarePh2 -= 1.0f;
      float lp, bp, hp;
      mSnareBp.run(nz, lp, bp, hp);
      drums += mSnareTone * (0.6f * std::sin(kTwoPi * mSnarePh1) + 0.4f * std::sin(kTwoPi * mSnarePh2)) +
               mSnareAmp * (0.9f * bp + 0.35f * hp);
      mSnareTone *= mSnareToneDecay;
      mSnareAmp *= mSnareDecay;
    }
    // Cross-stick / count-in sticks
    if (mRimAmp > 1e-4f)
    {
      mRimPhase += 1650.0f * mInvRate;
      if (mRimPhase >= 1.0f)
        mRimPhase -= 1.0f;
      drums += mRimAmp * (0.7f * std::sin(kTwoPi * mRimPhase) + 0.4f * nz);
      mRimAmp *= mRimDecay;
    }
    // Toms (fills)
    if (mTomAmp > 1e-4f)
    {
      const float f = mTomBase * (1.0f + 0.6f * mTomPitch);
      mTomPitch *= mTomPitchDecay;
      mTomPhase += f * mInvRate;
      if (mTomPhase >= 1.0f)
        mTomPhase -= 1.0f;
      drums += mTomAmp * (std::sin(kTwoPi * mTomPhase) + 0.08f * nz);
      mTomAmp *= mTomDecay;
    }
    // Cymbals: six detuned square waves (a "metal" tone) plus noise, filtered.
    if (mHatAmp > 1e-4f || mRideAmp > 1e-4f || mCrashAmp > 1e-4f)
    {
      static constexpr float kMetalHz[6] = {205.3f, 304.4f, 369.6f, 522.7f, 540.0f, 800.0f};
      float metal = 0.0f;
      for (int j = 0; j < 6; ++j)
      {
        mMetal[j] += kMetalHz[j] * 1.6f * mInvRate;
        if (mMetal[j] >= 1.0f)
          mMetal[j] -= 1.0f;
        metal += mMetal[j] < 0.5f ? 1.0f : -1.0f;
      }
      metal *= (1.0f / 6.0f);
      float lp, bp, hp;
      if (mHatAmp > 1e-4f)
      {
        mHatBp.run(0.7f * metal + 0.5f * nz, lp, bp, hp);
        float lp2, bp2, hp2;
        mHatHp.run(bp, lp2, bp2, hp2);
        cymbals += mHatAmp * hp2 * 1.6f;
        mHatAmp *= mHatDecay;
      }
      if (mRideAmp > 1e-4f)
      {
        mRideBp.run(0.8f * metal + 0.3f * nz, lp, bp, hp);
        cymbals += mRideAmp * bp;
        mRideAmp *= mRideDecay;
      }
      if (mCrashAmp > 1e-4f)
      {
        mCrashHp.run(0.75f * nz + 0.45f * metal, lp, bp, hp);
        cymbals += mCrashAmp * hp;
        mCrashAmp *= mCrashDecay;
      }
    }
    if (mBellAmp > 1e-4f)
    {
      mBellPh1 += 830.0f * mInvRate;
      mBellPh2 += 1245.0f * mInvRate;
      if (mBellPh1 >= 1.0f)
        mBellPh1 -= 1.0f;
      if (mBellPh2 >= 1.0f)
        mBellPh2 -= 1.0f;
      cymbals += mBellAmp * (0.6f * std::sin(kTwoPi * mBellPh1) + 0.4f * std::sin(kTwoPi * mBellPh2));
      mBellAmp *= mBellDecay;
    }
    mLastNoise = nz;

    // Bass: band-limited saw + sine sub, through a low-pass that closes after each pluck.
    float bass = 0.0f;
    const float bassAmp = mBass.tick();
    if (bassAmp > 1e-4f)
    {
      const float dt = mBassFreq * mInvRate;
      mBassPhase += dt;
      if (mBassPhase >= 1.0f)
        mBassPhase -= 1.0f;
      float saw = 2.0f * mBassPhase - 1.0f;
      if (mBassPhase < dt)
      {
        const float t = mBassPhase / dt;
        saw -= t + t - t * t - 1.0f;
      }
      else if (mBassPhase > 1.0f - dt)
      {
        const float t = (mBassPhase - 1.0f) / dt;
        saw -= t * t + t + t + 1.0f;
      }
      if (++mBassFilterTick >= 32)
      {
        mBassFilterTick = 0;
        mBassLp.set(mSampleRate, 160.0 + 1700.0 * mBassBright, 0.9);
      }
      mBassBright *= mBassBrightDecay;
      float lp, bp, hp;
      mBassLp.run(saw, lp, bp, hp);
      const float x = 0.55f * lp + 0.7f * std::sin(kTwoPi * mBassPhase);
      bass = bassAmp * 1.2f * x / (1.0f + 0.5f * std::fabs(x));
    }

    // Keys: an electric-piano-like tone (sine + a fading 2nd harmonic) for each chord note.
    float keys = 0.0f;
    const float keysAmp = mKeys.tick();
    if (keysAmp > 1e-4f)
    {
      for (int v = 0; v < mKeysVoices; ++v)
      {
        mKeysPhase[v] += mKeysFreq[v] * mInvRate;
        if (mKeysPhase[v] >= 1.0f)
          mKeysPhase[v] -= 1.0f;
        keys += std::sin(kTwoPi * mKeysPhase[v]) + 0.35f * mKeysBright * std::sin(2.0f * kTwoPi * mKeysPhase[v]);
      }
      keys *= keysAmp * 0.11f;
      mKeysBright *= mKeysBrightDecay;
    }

    // Metronome click (only in click mode)
    float click = 0.0f;
    if (mClickAmp > 1e-4f)
    {
      mClickPhase += mClickFreq * mInvRate;
      if (mClickPhase >= 1.0f)
        mClickPhase -= 1.0f;
      click = mClickAmp * std::sin(kTwoPi * mClickPhase);
      mClickAmp *= mClickDecay;
    }

    // Mix: cymbals a little to the right, keys a little to the left.
    const float l = drumMix * (drums + 0.8f * cymbals) + bassMix * bass + keysMix * keys + vol * click;
    const float r = drumMix * (drums + cymbals) + bassMix * bass + keysMix * 0.8f * keys + vol * click;
    left[i] += softClip(l);
    right[i] += softClip(r);
  }
  return true;
}

bool Jam::voicesActive() const
{
  return mKickAmp > 1e-4f || mSnareAmp > 1e-4f || mSnareTone > 1e-4f || mRimAmp > 1e-4f || mTomAmp > 1e-4f ||
         mHatAmp > 1e-4f || mRideAmp > 1e-4f || mCrashAmp > 1e-4f || mBellAmp > 1e-4f || mClickAmp > 1e-4f ||
         mBass.amp > 1e-4f || mKeys.amp > 1e-4f;
}

// ---- Playing one step
void Jam::startStep(int step)
{
  if (step % mStepsPerBeat == 0)
    mBeatShown.store(step / mStepsPerBeat, std::memory_order_relaxed);

  if (mRunning == 0) // plain metronome
  {
    if (step % 4 == 0)
      hitClick(step == 0);
    mBarShown.store(-1, std::memory_order_relaxed);
    return;
  }
  if (mBar < 0) // count-in: sticks on each beat
  {
    mBarShown.store(-1, std::memory_order_relaxed);
    if (step % mStepsPerBeat == 0)
      hitRim(step == 0 ? 1.0f : 0.75f);
    return;
  }

  const GrooveDef& g = grooveDef(mRunning);
  const int prog = effectiveProgression();
  if (step == 0)
    mBarShown.store(mBar % Jam::progressionBars(prog), std::memory_order_relaxed);

  // Fill requested: this bar if the fill hasn't started yet, otherwise the next.
  if (mFillRequest.exchange(false, std::memory_order_relaxed))
  {
    const int fillStart = static_cast<int>(std::strspn(mFill, "_"));
    if (!mFillThisBar && step <= fillStart)
    {
      mFillThisBar = true;
      mFillsPlayed.fetch_add(1);
    }
    else if (!mFillThisBar)
      mFillNextBar = true;
  }

  const bool human = mHumanize.load(std::memory_order_relaxed);
  auto vel = [&](char c) {
    float v = velocity(c);
    if (human && v > 0)
      v *= 0.92f + 0.12f * random01();
    if (mChorusNow)
      v *= 1.08f;
    return v;
  };

  const bool inFill = mFillThisBar && mFill[step] != '_';
  bool crashed = false;
  if (step == 0 && mCrashNext)
  {
    mCrashNext = false;
    hitCrash(vel('X'));
    crashed = true;
  }

  // Kick (and hi-hat foot)
  const char k = g.kick[step];
  if (k == 'f')
    hitHat(0.35f, false);
  else if (k != '.')
    hitKick(vel(k));

  // Snare, or the fill
  if (inFill)
  {
    const char f = mFill[step];
    if (f == 'h' || f == 'm' || f == 'l')
      hitTom(f, vel('x'));
    else if (f == 'K')
      hitKick(vel('X'));
    else if (f != '.')
      hitSnare(vel(f));
  }
  else
  {
    const char s = g.snare[step];
    if (s == 'k')
    {
      if (mChorusNow)
        hitSnare(vel('x')); // the chorus opens up from cross-stick to full snare
      else
        hitRim(vel('x'));
    }
    else if (s != '.')
      hitSnare(vel(s));
  }

  // Cymbals (they rest during a fill and under a crash)
  const char* cym = g.cymbal;
  bool toRide = false;
  if (mChorusNow)
  {
    if (g.chorusCymbal)
      cym = g.chorusCymbal;
    else
      toRide = true;
  }
  if (!inFill && !crashed && cym[0] != 0)
  {
    const char c = cym[step];
    switch (c)
    {
      case 'X': case 'x': case 'o':
        if (toRide)
          hitRide(vel(c), false);
        else
          hitHat(vel(c), false);
        break;
      case 'O': hitHat(vel('x'), true); break;
      case 'R': case 'r': hitRide(vel(c), false); break;
      case 'b': hitRide(vel('x'), true); break;
      case 'C': hitCrash(vel('x')); break;
      default: break;
    }
  }

  bassStep(g.bass[step], vel(g.bass[step] == 'R' ? 'X' : 'x'));
  if (g.keys[0] != 0)
    keysStep(g.keys[step], vel('x'));
}

// ---- Drum hits
void Jam::hitKick(float v)
{
  mKickAmp = 0.75f * v;
  mKickDecay = static_cast<float>(std::exp(-1.0 / ((0.16 + 0.14 * v) * mSampleRate)));
  mKickPitch = 1.0f;
  mKickPhase = 0.0f;
  mKickClick = 0.9f * v;
}

void Jam::hitSnare(float v)
{
  mSnareAmp = 0.55f * v;
  mSnareTone = 0.35f * v;
  mSnareDecay = static_cast<float>(std::exp(-1.0 / ((0.05 + 0.1 * v) * mSampleRate)));
}

void Jam::hitRim(float v)
{
  mRimAmp = 0.35f * v;
  mRimPhase = 0.0f;
}

void Jam::hitTom(char which, float v)
{
  mTomBase = which == 'h' ? 210.0f : (which == 'm' ? 150.0f : 98.0f);
  mTomAmp = 0.55f * v;
  mTomPitch = 1.0f;
  mTomPhase = 0.0f;
}

void Jam::hitHat(float v, bool open)
{
  mHatAmp = 0.22f * v;
  const double seconds = open ? 0.38 : (0.025 + 0.025 * v);
  mHatDecay = static_cast<float>(std::exp(-1.0 / (seconds * mSampleRate))); // a closed hit chokes an open one
}

void Jam::hitRide(float v, bool bell)
{
  mRideAmp = std::max(mRideAmp, 0.14f * v);
  if (bell)
    mBellAmp = 0.12f * v;
}

void Jam::hitCrash(float v) { mCrashAmp = 0.32f * v; }

void Jam::hitClick(bool accent)
{
  mClickFreq = accent ? 1600.0f : 1000.0f;
  mClickAmp = accent ? 0.6f : 0.4f;
  mClickPhase = 0.0f;
}

// ---- Bass and keys
int Jam::bassMidi(int bar, int interval) const
{
  const ChordDef& c = chordAt(effectiveProgression(), bar);
  const int pc = (mKey.load(std::memory_order_relaxed) + c.root) % 12;
  return 28 + ((pc - 4 + 12) % 12) + interval; // root between E1 and D#2
}

void Jam::bassStep(char symbol, float v)
{
  if (symbol == '-')
    return;
  if (symbol == '.')
  {
    mBass.gate = false;
    return;
  }
  const ChordDef& c = chordAt(effectiveProgression(), mBar);
  int interval = 0;
  switch (symbol)
  {
    case '3': interval = thirdOf(c.quality); break;
    case '4': interval = 5; break;
    case '5': interval = 7; break;
    case '6': interval = 9; break;
    case '7': interval = seventhOf(c.quality); break;
    case '8': interval = 12; break;
    default: break;
  }
  int midi = bassMidi(mBar, interval);
  if (symbol == 'a')
  {
    // Approach note: a half step below (or above) the next bar's root.
    const int here = bassMidi(mBar, 0);
    const int next = bassMidi(mBar + 1, 0);
    midi = next == here ? next - 2 : (next > here ? next - 1 : next + 1);
  }
  mBassMidi = midi;
  mBassFreq = midiToHz(midi);
  const bool dead = symbol == 'x';
  mBass.gate = true;
  mBass.target = (dead ? 0.35f : 0.62f) * v;
  mBass.decay = static_cast<float>(std::exp(-1.0 / (1.4 * mSampleRate)));
  mBass.shortLeft = dead ? static_cast<int>(0.05 * mSampleRate) : -1;
  mBassBright = dead ? 0.15f : 0.45f + 0.5f * v;
}

void Jam::keysStep(char symbol, float v)
{
  if (symbol == '-')
    return;
  if (symbol == '.')
  {
    mKeys.gate = false;
    return;
  }
  const ChordDef& c = chordAt(effectiveProgression(), mBar);
  const int root = mKey.load(std::memory_order_relaxed) + c.root;
  int tones[4] = {0, thirdOf(c.quality), 7, seventhOf(c.quality)};
  const bool seventh = c.quality == '7' || c.quality == 'n' || c.quality == 'j';
  mKeysVoices = seventh ? 4 : 3;
  for (int i = 0; i < mKeysVoices; ++i)
  {
    // Close voicing around middle C, so chord changes move smoothly.
    int note = 48 + ((root + tones[i]) % 12);
    while (note < 55)
      note += 12;
    while (note > 66)
      note -= 12;
    mKeysFreq[i] = midiToHz(note);
  }
  const bool stab = symbol == 's';
  mKeys.gate = true;
  mKeys.target = (stab ? 1.1f : 0.8f) * v;
  mKeys.decay = static_cast<float>(std::exp(-1.0 / ((stab ? 0.25 : 1.8) * mSampleRate)));
  mKeys.shortLeft = stab ? static_cast<int>(0.11 * mSampleRate) : -1;
  mKeysBright = 1.0f;
}

} // namespace ampengine
