// [tag:launch_pid] Closed-loop launch control: retard PID first, then spark cut PID.

#include "pch.h"

#include "launch_control.h"
#include "advance_map.h"

static void setupPidLaunch() {
	engineConfiguration->launchControlEnabled = true;
	engineConfiguration->launchPidEnabled = true;
	engineConfiguration->launchActivationMode = ALWAYS_ACTIVE_LAUNCH;
	engineConfiguration->launchSpeedThreshold = 0;
	engineConfiguration->launchTpsThreshold = 10;
	engineConfiguration->launchRpm = 4000;
	engineConfiguration->launchRpmWindow = 500;
	engineConfiguration->launchSparkCutEnable = true;
	engineConfiguration->launchFuelCutEnable = false;
	engineConfiguration->launchPidCutRpmOffset = 150;
	engineConfiguration->launchPidHardCutRpmOffset = 500;

	engineConfiguration->launchRetardPid = {};
	engineConfiguration->launchRetardPid.pFactor = 0.02f;
	engineConfiguration->launchRetardPid.minValue = 0;
	engineConfiguration->launchRetardPid.maxValue = 20;

	engineConfiguration->launchCutPid = {};
	engineConfiguration->launchCutPid.pFactor = 0.1f;
	engineConfiguration->launchCutPid.minValue = 0;
	engineConfiguration->launchCutPid.maxValue = 80;

	Sensor::setMockValue(SensorType::DriverThrottleIntent, 50);
}

static void runAt(float rpm, int iterations = 1) {
	Sensor::setMockValue(SensorType::Rpm, rpm);
	for (int i = 0; i < iterations; i++) {
		advanceTimeUs(5000);
		engine->launchController.update();
	}
}

TEST(LaunchPid, InactiveBelowWindow) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	auto& launch = engine->launchController;

	runAt(3000);
	EXPECT_FALSE(launch.isLaunchPidActive);
	EXPECT_FLOAT_EQ(0, launch.getPidTimingRetard());
	EXPECT_FLOAT_EQ(0, launch.getSparkSkipRatio());
}

TEST(LaunchPid, ActiveInWindowButNoCorrectionBelowTarget) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	auto& launch = engine->launchController;

	runAt(3800);
	EXPECT_TRUE(launch.isPreLaunchCondition);
	EXPECT_TRUE(launch.isLaunchPidActive);
	EXPECT_FLOAT_EQ(0, launch.getPidTimingRetard());
	EXPECT_FLOAT_EQ(0, launch.getSparkSkipRatio());
}

TEST(LaunchPid, RetardFirstThenCut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	auto& launch = engine->launchController;

	// 100 rpm over Launch RPM, still under the cut target (4150): timing only
	runAt(4100);
	EXPECT_NEAR(2.0f, launch.getPidTimingRetard(), 1e-3);	// 0.02 * 100
	EXPECT_FLOAT_EQ(0, launch.getSparkSkipRatio());

	// 350 rpm over: retard 7 deg, cut 0.1 * 200 = 20%
	runAt(4350);
	EXPECT_NEAR(7.0f, launch.getPidTimingRetard(), 1e-3);
	EXPECT_NEAR(0.2f, launch.getSparkSkipRatio(), 1e-4);

	// way over (but under the safety hard cut): both clamp at their max
	runAt(4490);
	EXPECT_NEAR(9.8f, launch.getPidTimingRetard(), 1e-3);
	EXPECT_NEAR(0.34f, launch.getSparkSkipRatio(), 1e-4);
	engineConfiguration->launchRetardPid.maxValue = 5;
	engineConfiguration->launchCutPid.maxValue = 25;
	runAt(4490);
	EXPECT_NEAR(5.0f, launch.getPidTimingRetard(), 1e-3);
	EXPECT_NEAR(0.25f, launch.getSparkSkipRatio(), 1e-4);
}

TEST(LaunchPid, IntegralWindsUpOnlyToLimitAndResets) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	engineConfiguration->launchRetardPid.pFactor = 0;
	engineConfiguration->launchRetardPid.iFactor = 0.1f;
	auto& launch = engine->launchController;

	// 100 rpm error for 1s: I term 0.1 * 1s * 100 = 10 deg
	runAt(4100, 200);
	EXPECT_NEAR(10.0f, launch.getPidTimingRetard(), 0.1f);

	// another 3s would ask for 40 deg, conditional integration stops at max
	runAt(4100, 600);
	EXPECT_NEAR(20.0f, launch.getPidTimingRetard(), 1e-3);

	// leaving the window resets both loops
	runAt(2000);
	EXPECT_FALSE(launch.isLaunchPidActive);
	runAt(4000);
	EXPECT_NEAR(0, launch.getPidTimingRetard(), 0.01f);
}

TEST(LaunchPid, SafetyHardCutOnlyAboveOffset) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	auto& launch = engine->launchController;

	runAt(4300);
	EXPECT_FALSE(launch.isLaunchSparkRpmRetardCondition());
	runAt(4600);
	EXPECT_TRUE(launch.isLaunchSparkRpmRetardCondition());

	engineConfiguration->launchPidHardCutRpmOffset = 0;
	runAt(7000);
	EXPECT_FALSE(launch.isLaunchSparkRpmRetardCondition());
}

TEST(LaunchPid, IgnitionCutDisabledMeansRetardOnly) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	engineConfiguration->launchSparkCutEnable = false;
	auto& launch = engine->launchController;

	runAt(4400);
	EXPECT_GT(launch.getPidTimingRetard(), 0);
	EXPECT_FLOAT_EQ(0, launch.getSparkSkipRatio());
}

TEST(LaunchPid, DisabledFallsBackToOpenLoop) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	engineConfiguration->launchPidEnabled = false;
	auto& launch = engine->launchController;

	runAt(4400);
	EXPECT_FALSE(launch.isLaunchPidActive);
	EXPECT_FLOAT_EQ(0, launch.getPidTimingRetard());
	// open-loop hard cut at Launch RPM is back
	EXPECT_TRUE(launch.isLaunchSparkRpmRetardCondition());
}

TEST(LaunchPid, RetardReachesIgnitionAdvance) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupPidLaunch();
	engineConfiguration->enableLaunchRetard = true;
	engineConfiguration->launchTimingRetard = -10;	// absolute timing must be ignored in PID mode

	runAt(4100);
	const float pidRetard = engine->launchController.getPidTimingRetard();
	ASSERT_NEAR(2.0f, pidRetard, 1e-3);

	const float withPid = getAdvanceCorrections(/*load*/ 50);
	engineConfiguration->launchPidEnabled = false;
	const float withoutPid = getAdvanceCorrections(50);
	EXPECT_NEAR(withoutPid - pidRetard, withPid, 1e-3);

	// running advance is not forced to the absolute launch angle
	engineConfiguration->launchPidEnabled = true;
	EXPECT_NE(-10, getRunningAdvance(4100, 50));
}
