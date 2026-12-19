// [tag:launch_rpm_hold] [tag:launch_cut_pattern]

#include "pch.h"

#include "launch_control.h"
#include "launch_rpm_hold.h"
#include "defaults.h"
#include "rolling_launch.h"

namespace {

constexpr LaunchRpmHoldController::Params pOnly{25, 0, 90, 300};

void setupHoldLaunch() {
	engineConfiguration->launchControlEnabled = true;
	engineConfiguration->launchActivationMode = ALWAYS_ACTIVE_LAUNCH;
	engineConfiguration->launchSpeedThreshold = 0;
	engineConfiguration->launchTpsThreshold = 10;
	engineConfiguration->launchRpmThreshold = 0;
	engineConfiguration->launchRpm = 4000;
	engineConfiguration->launchRpmWindow = 500;
	engineConfiguration->launchCorrectionsEndRpm = 100;
	engineConfiguration->initialIgnitionCutPercent = 10;
	engineConfiguration->finalIgnitionCutPercentBeforeLaunch = 30;
	engineConfiguration->launchSparkCutEnable = true;
	engineConfiguration->launchFuelCutEnable = false;
	config->launchRpmHoldEnabled = true;
	config->launchRpmHoldP = 25;
	config->launchRpmHoldI = 0;
	config->launchRpmHoldMaxCut = 90;
	config->launchRpmHoldHardCutMargin = 300;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 50);
}

float launchAt(float rpm) {
	Sensor::setMockValue(SensorType::Rpm, rpm);
	advanceTimeUs(5000);
	engine->launchController.update();
	return engine->launchController.getSparkSkipRatio();
}

} // namespace

// ------------------------------------------------------------------ controller

TEST(LaunchRpmHoldController, ProportionalAndFeedForward) {
	LaunchRpmHoldController c;
	EXPECT_NEAR(0.25f, c.update(4100, 4000, 0, pOnly, 0.005f), 1e-5);
	EXPECT_NEAR(0.35f, c.update(4100, 4000, 0.1f, pOnly, 0.005f), 1e-5);
	// below target the P term pulls the feed-forward down
	EXPECT_NEAR(0.15f, c.update(3900, 4000, 0.4f, pOnly, 0.005f), 1e-5);
	EXPECT_NEAR(0.0f, c.update(3500, 4000, 0.1f, pOnly, 0.005f), 1e-5);
}

TEST(LaunchRpmHoldController, MaxCutClampsBelowTheMargin) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{25, 0, 90, 500};
	EXPECT_NEAR(0.9f, c.update(4450, 4000, 0, p, 0.005f), 1e-5);
}

TEST(LaunchRpmHoldController, FullCutAboveMarginKeepsIntegral) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 90, 300};
	c.update(4100, 4000, 0, p, 0.01f);
	const float integral = c.getIntegral();
	EXPECT_GT(integral, 0);
	EXPECT_FLOAT_EQ(1.0f, c.update(4301, 4000, 0, p, 0.01f));
	EXPECT_FLOAT_EQ(integral, c.getIntegral());
}

TEST(LaunchRpmHoldController, IntegralGrowsOverTime) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 90, 300};
	// 400 % per s per 100 rpm, 100 rpm over, 10 ms steps: +4 % each
	for (int i = 0; i < 10; i++) {
		c.update(4100, 4000, 0, p, 0.01f);
	}
	EXPECT_NEAR(0.4f, c.getIntegral(), 1e-4);
	EXPECT_NEAR(0.4f, c.getOutput(), 1e-4);
}

TEST(LaunchRpmHoldController, NoWindUpWhileRevvingFromFarBelow) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 90, 300};
	for (int i = 0; i < 100; i++) {
		c.update(3000, 4000, 0, p, 0.01f);
	}
	EXPECT_FLOAT_EQ(0, c.getIntegral());
}

TEST(LaunchRpmHoldController, NoWindUpIntoSaturation) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{100, 400, 50, 300};
	// P alone asks for 200 %: output saturated at 50 %, the integral must not keep growing
	for (int i = 0; i < 100; i++) {
		c.update(4200, 4000, 0, p, 0.01f);
	}
	EXPECT_FLOAT_EQ(0.5f, c.getOutput());
	EXPECT_FLOAT_EQ(0, c.getIntegral());
	// and not below zero output either
	for (int i = 0; i < 100; i++) {
		c.update(3800, 4000, 0, p, 0.01f);
	}
	EXPECT_FLOAT_EQ(0, c.getOutput());
	EXPECT_FLOAT_EQ(0, c.getIntegral());
}

TEST(LaunchRpmHoldController, IntegralClampedToMaxCut) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 30, 300};
	// below target with feed-forward: the integral may go negative, but not past -maxCut
	for (int i = 0; i < 1000; i++) {
		c.update(3900, 4000, 0.9f, p, 0.01f);
	}
	EXPECT_NEAR(-0.3f, c.getIntegral(), 1e-5);
}

TEST(LaunchRpmHoldController, InvalidTimeStepSkipsIntegral) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 90, 300};
	c.update(4100, 4000, 0, p, 0);
	c.update(4100, 4000, 0, p, -1);
	c.update(4100, 4000, 0, p, 0.5f);
	EXPECT_FLOAT_EQ(0, c.getIntegral());
}

TEST(LaunchRpmHoldController, Reset) {
	LaunchRpmHoldController c;
	LaunchRpmHoldController::Params p{0, 400, 90, 300};
	c.update(4100, 4000, 0, p, 0.01f);
	c.reset();
	EXPECT_FLOAT_EQ(0, c.getIntegral());
	EXPECT_FLOAT_EQ(0, c.getOutput());
}

// ------------------------------------------------------------------ standing launch

TEST(LaunchRpmHold, Defaults) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	EXPECT_FALSE(config->launchRpmHoldEnabled);
	EXPECT_FALSE(config->rollingLaunchRpmHoldEnabled);
	EXPECT_EQ(LCP_RANDOM, config->launchCutPattern);
	EXPECT_EQ(90, config->launchRpmHoldMaxCut);
	EXPECT_EQ(300, config->launchRpmHoldHardCutMargin);
	EXPECT_EQ(25, config->launchRpmHoldP);
	EXPECT_EQ(400, config->launchRpmHoldI);
	EXPECT_FALSE(config->revLimitSoftCutEnabled);
	EXPECT_EQ(LCP_RANDOM, config->revLimitCutPattern);
	EXPECT_EQ(100, config->revLimitHoldBelow);
	EXPECT_EQ(300, config->revLimitSoftCutWindow);
	EXPECT_EQ(10, config->revLimitInitialCut);
	EXPECT_EQ(40, config->revLimitFinalCut);
	EXPECT_EQ(90, config->revLimitHoldMaxCut);
	EXPECT_EQ(25, config->revLimitHoldP);
	EXPECT_EQ(400, config->revLimitHoldI);
}

TEST(LaunchRpmHold, OldTuneGetsDefaultsOnBurn) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	config->launchRpmHoldMaxCut = 0;
	config->launchRpmHoldHardCutMargin = 0;
	config->launchRpmHoldP = 0;
	config->launchRpmHoldI = 0;
	config->revLimitHoldBelow = 0;
	config->revLimitSoftCutWindow = 0;
	config->revLimitInitialCut = 0;
	config->revLimitFinalCut = 0;
	config->revLimitHoldMaxCut = 0;
	config->revLimitHoldP = 0;
	config->revLimitHoldI = 0;
	EXPECT_TRUE(applyDefaultsOrFixAfterBurn(nullptr));
	EXPECT_EQ(25, config->launchRpmHoldP);
	EXPECT_EQ(300, config->launchRpmHoldHardCutMargin);
	EXPECT_EQ(100, config->revLimitHoldBelow);
	EXPECT_EQ(400, config->revLimitHoldI);
	EXPECT_FALSE(config->launchRpmHoldEnabled);
	// a tuned value is left alone
	config->launchRpmHoldP = 40;
	applyDefaultsOrFixAfterBurn(nullptr);
	EXPECT_EQ(40, config->launchRpmHoldP);
}

TEST(LaunchRpmHold, ReplacesTheFullCutAtLaunchRpm) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	auto& lc = engine->launchController;

	// 100 rpm over: feed-forward 30 % (end of the ramp) + P 25 %
	EXPECT_NEAR(0.55f, launchAt(4100), 1e-4);
	EXPECT_TRUE(lc.isLaunchRpmHoldActive);
	EXPECT_NEAR(55, lc.launchRpmHoldCut, 1e-2);
	// the full cut moved to Launch RPM + margin
	EXPECT_EQ(4300, lc.retardThresholdRpm);
	EXPECT_FALSE(lc.isLaunchSparkRpmRetardCondition());
	launchAt(4301);
	EXPECT_TRUE(lc.isLaunchSparkRpmRetardCondition());
	EXPECT_FLOAT_EQ(1.0f, lc.getSparkSkipRatio());
}

TEST(LaunchRpmHold, RampBelowTargetIsFeedForward) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	config->launchRpmHoldP = 0;
	// pre-launch window 3500..3900 ramps 10 % -> 30 %
	EXPECT_NEAR(0.10f, launchAt(3500), 1e-4);
	EXPECT_NEAR(0.20f, launchAt(3700), 1e-4);
	EXPECT_NEAR(0.30f, launchAt(3950), 1e-4);
	EXPECT_NEAR(0.30f, engine->launchController.calculateOpenLoopRampRatio(3950), 1e-4);
	// below the window: no hold
	EXPECT_FLOAT_EQ(0, launchAt(3000));
	EXPECT_FALSE(engine->launchController.isLaunchRpmHoldActive);
}

TEST(LaunchRpmHold, IntegratesOverTime) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	config->launchRpmHoldP = 0;
	config->launchRpmHoldI = 400;
	engineConfiguration->initialIgnitionCutPercent = 0;
	engineConfiguration->finalIgnitionCutPercentBeforeLaunch = 0;
	float first = launchAt(4050);
	for (int i = 0; i < 20; i++) {
		launchAt(4050);
	}
	// 400 %/s per 100 rpm × 0.5 × 0.1 s = 20 %
	EXPECT_NEAR(0.20f, engine->launchController.getSparkSkipRatio(), 0.01f);
	EXPECT_LT(first, engine->launchController.getSparkSkipRatio());
	EXPECT_NEAR(20, engine->launchController.launchRpmHoldIntegral, 1);
}

TEST(LaunchRpmHold, DisabledKeepsTheOriginalFullCut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	config->launchRpmHoldEnabled = false;
	EXPECT_FLOAT_EQ(1.0f, launchAt(4100));
	EXPECT_EQ(4000, engine->launchController.retardThresholdRpm);
	EXPECT_FALSE(engine->launchController.isLaunchRpmHoldActive);
}

TEST(LaunchRpmHold, NeedsIgnitionCut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	engineConfiguration->launchSparkCutEnable = false;
	EXPECT_FLOAT_EQ(0, launchAt(4100));
	EXPECT_FALSE(engine->launchController.isLaunchRpmHoldActive);
	// and the full cut does not move
	EXPECT_EQ(4000, engine->launchController.retardThresholdRpm);
}

TEST(LaunchRpmHold, PatternSelection) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupHoldLaunch();
	config->launchCutPattern = LCP_EVEN_ROTATING;
	config->revLimitCutPattern = LCP_EVEN;

	launchAt(3000);
	engine->engineState.updateSparkSkip();
	EXPECT_EQ(LCP_RANDOM, engine->hardSparkLimiter.getPattern());

	launchAt(4100);
	engine->engineState.updateSparkSkip();
	EXPECT_EQ(LCP_EVEN_ROTATING, engine->hardSparkLimiter.getPattern());
	// the soft limiter never takes a pattern
	engine->softSparkLimiter.setPattern(LCP_EVEN);
	EXPECT_EQ(LCP_RANDOM, engine->softSparkLimiter.getPattern());
}

// ------------------------------------------------------------------ cut patterns

namespace {
int countSkips(SoftSparkLimiter& l, int sparks, int cylinders, int* perSlot = nullptr, int* lastGap = nullptr) {
	int n = 0, last = -1, gap = -1;
	for (int i = 0; i < sparks; i++) {
		if (l.shouldSkip(i % cylinders)) {
			n++;
			if (perSlot != nullptr) {
				perSlot[i % cylinders]++;
			}
			if (last >= 0) {
				gap = i - last;
			}
			last = i;
		}
	}
	if (lastGap != nullptr) {
		*lastGap = gap;
	}
	return n;
}
} // namespace

TEST(LaunchCutPattern, EvenSpacing) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 6;
	SoftSparkLimiter l(true);
	l.setPattern(LCP_EVEN);
	l.updateTargetSkipRatio(0, 0, 0.25f);
	int previous = -1;
	for (int i = 0; i < 40; i++) {
		if (l.shouldSkip(i % 6)) {
			if (previous >= 0) {
				EXPECT_EQ(4, i - previous);
			}
			previous = i;
		}
	}
	EXPECT_EQ(10, countSkips(l, 40, 6));
}

TEST(LaunchCutPattern, EvenLocksOntoOneCylinder) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	SoftSparkLimiter l(true);
	l.setPattern(LCP_EVEN);
	l.updateTargetSkipRatio(0, 0, 0.25f);
	int perSlot[4] = {};
	EXPECT_EQ(25, countSkips(l, 100, 4, perSlot));
	int used = 0;
	for (int s : perSlot) {
		used += s > 0 ? 1 : 0;
	}
	EXPECT_EQ(1, used);
}

TEST(LaunchCutPattern, RotatingSharesAndKeepsTheRatio) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	SoftSparkLimiter l(true);
	l.setPattern(LCP_EVEN_ROTATING);
	l.updateTargetSkipRatio(0, 0, 0.25f);
	int perSlot[4] = {};
	const int skips = countSkips(l, 4000, 4, perSlot);
	EXPECT_NEAR(1000, skips, 2);
	for (int s : perSlot) {
		EXPECT_NEAR(250, s, 10);
	}
}

TEST(LaunchCutPattern, RotatingImbalanceStaysWithinLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	SoftSparkLimiter l(true);
	l.setPattern(LCP_EVEN_ROTATING);
	l.updateTargetSkipRatio(0, 0, 0.5f);
	int perSlot[4] = {};
	countSkips(l, 997, 4, perSlot);
	int lo = perSlot[0], hi = perSlot[0];
	for (int s : perSlot) {
		lo = std::min(lo, s);
		hi = std::max(hi, s);
	}
	EXPECT_LE(hi - lo, SoftSparkLimiter::rotationImbalanceLimit);
}

TEST(LaunchCutPattern, ZeroAndFullCut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	for (auto pattern : {LCP_EVEN, LCP_EVEN_ROTATING}) {
		SoftSparkLimiter l(true);
		l.setPattern(pattern);
		l.updateTargetSkipRatio(0, 0, 0);
		EXPECT_EQ(0, countSkips(l, 100, 4));
		l.updateTargetSkipRatio(0, 0, 1);
		EXPECT_EQ(100, countSkips(l, 100, 4));
	}
}

TEST(LaunchCutPattern, SoftLimiterUnaffected) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	SoftSparkLimiter soft(false);
	soft.setPattern(LCP_EVEN);
	EXPECT_EQ(LCP_RANDOM, soft.getPattern());
	soft.updateTargetSkipRatio(0.5f, 0, 0);
	// random with its no-two-in-a-row rule: never two skips back to back
	bool previous = false;
	for (int i = 0; i < 200; i++) {
		bool skip = soft.shouldSkip(i % 4);
		EXPECT_FALSE(skip && previous);
		previous = skip;
	}
}

// ------------------------------------------------------------------ rolling launch

namespace {
RollingLaunchControl& armRolling(float rpm) {
	engineConfiguration->rollingLaunchEnabled = true;
	engineConfiguration->rollingLaunchMinArmRpm = 2500;
	engineConfiguration->rollingLaunchMinVss = 10;
	engineConfiguration->rollingLaunchRpmWindow = 500;
	engineConfiguration->rollingLaunchMaxRpm = 7000;
	config->rollingLaunchRpmHoldEnabled = true;
	config->launchRpmHoldP = 25;
	config->launchRpmHoldI = 0;
	config->launchRpmHoldMaxCut = 90;
	config->launchRpmHoldHardCutMargin = 300;
	auto& rl = engine->module<RollingLaunchControl>().unmock();
	rl.luaRollingLaunchState = true;
	Sensor::setMockValue(SensorType::VehicleSpeed, 40);
	Sensor::setMockValue(SensorType::Rpm, rpm);
	rl.onSlowCallback();
	return rl;
}

float rollingAt(RollingLaunchControl& rl, float rpm) {
	Sensor::setMockValue(SensorType::Rpm, rpm);
	advanceTimeUs(5000);
	rl.onSlowCallback();
	rl.onFastCallback();
	return rl.getSparkSkipRatio();
}
} // namespace

TEST(RollingLaunchRpmHold, HoldsTheCapturedTarget) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& rl = armRolling(3000);
	EXPECT_TRUE(rl.isRollingLaunchArmed);
	EXPECT_FLOAT_EQ(3500, rl.rollingLaunchTargetRpm);
	EXPECT_TRUE(rl.isRpmHoldActive());
	// no feed-forward: 100 rpm over the target gives P alone
	EXPECT_NEAR(0.25f, rollingAt(rl, 3600), 1e-4);
	EXPECT_NEAR(0.0f, rollingAt(rl, 3300), 1e-4);
}

TEST(RollingLaunchRpmHold, FullCutAboveMargin) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& rl = armRolling(3000);
	EXPECT_FLOAT_EQ(1.0f, rollingAt(rl, 3801));
}

TEST(RollingLaunchRpmHold, ReleaseResets) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	config->launchRpmHoldI = 400;
	auto& rl = armRolling(3000);
	config->launchRpmHoldI = 400;
	for (int i = 0; i < 10; i++) {
		rollingAt(rl, 3600);
	}
	EXPECT_GT(rl.rollingLaunchRpmHoldIntegral, 0);
	rl.luaRollingLaunchState = false;
	EXPECT_FLOAT_EQ(0, rollingAt(rl, 3600));
	EXPECT_FALSE(rl.isRpmHoldActive());
	EXPECT_FLOAT_EQ(0, rl.rollingLaunchRpmHoldIntegral);
}

TEST(RollingLaunchRpmHold, WithoutHoldUsesTheOpenLoopRamp) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	auto& rl = armRolling(3000);
	config->rollingLaunchRpmHoldEnabled = false;
	// open loop: 0 at capture, 1 at target
	EXPECT_NEAR(0.5f, rollingAt(rl, 3250), 1e-4);
}

TEST(RollingLaunchRpmHold, ArmedRollingLaunchSelectsTheLaunchPattern) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	config->launchCutPattern = LCP_EVEN;
	auto& rl = armRolling(3000);
	rollingAt(rl, 3400);
	engine->engineState.updateSparkSkip();
	EXPECT_EQ(LCP_EVEN, engine->hardSparkLimiter.getPattern());
}
