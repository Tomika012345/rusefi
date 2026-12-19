// [tag:rev_limit_soft_cut]

#include "pch.h"

#include "limp_manager.h"
#include "launch_control.h"

namespace {

void setupSoftCut() {
	engineConfiguration->cutSparkOnHardLimit = true;
	engineConfiguration->cutFuelOnHardLimit = false;
	engineConfiguration->useCltBasedRpmLimit = false;
	engineConfiguration->rpmHardLimit = 7000;
	engineConfiguration->rpmHardLimitHyst = 200;
	config->revLimitSoftCutEnabled = true;
	config->revLimitHoldBelow = 100;
	config->revLimitSoftCutWindow = 300;
	config->revLimitInitialCut = 10;
	config->revLimitFinalCut = 40;
	config->revLimitHoldMaxCut = 90;
	config->revLimitHoldP = 25;
	config->revLimitHoldI = 0;
}

float softCutAt(LimpManager& lm, float rpm) {
	advanceTimeUs(5000);
	lm.updateState(rpm, getTimeNowNt());
	return lm.getRevLimitSoftCutRatio();
}

} // namespace

TEST(RevLimitSoftCut, OffByDefaultAndWhenDisabled) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	config->revLimitSoftCutEnabled = false;
	EXPECT_FLOAT_EQ(0, softCutAt(lm, 6950));
}

TEST(RevLimitSoftCut, NeedsCutSparkOnRpmLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	engineConfiguration->cutSparkOnHardLimit = false;
	EXPECT_FLOAT_EQ(0, softCutAt(lm, 6950));
}

TEST(RevLimitSoftCut, FeedForwardRampsAcrossTheWindow) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	config->revLimitHoldP = 0;
	// hold 6900, window 6600..6900: 10 % -> 40 %
	EXPECT_FLOAT_EQ(0, softCutAt(lm, 6599));
	EXPECT_NEAR(0.10f, softCutAt(lm, 6600), 1e-4);
	EXPECT_NEAR(0.25f, softCutAt(lm, 6750), 1e-4);
	EXPECT_NEAR(0.40f, softCutAt(lm, 6900), 1e-4);
}

TEST(RevLimitSoftCut, HoldsBelowTheLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	// 100 over the hold target (at the limit itself): 40 % feed-forward + 25 % P
	EXPECT_NEAR(0.65f, softCutAt(lm, 7000), 1e-4);
	EXPECT_TRUE(lm.isRevLimitSoftCutActive());
	// above target + margin (the limit): full soft cut, and the hysteresis cut still applies
	EXPECT_FLOAT_EQ(1.0f, softCutAt(lm, 7001));
	EXPECT_FALSE(lm.allowIgnition());
}

TEST(RevLimitSoftCut, HardCutStaysAtTheLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	softCutAt(lm, 6950);
	EXPECT_TRUE(lm.allowIgnition());
	softCutAt(lm, 7050);
	EXPECT_FALSE(lm.allowIgnition());
}

TEST(RevLimitSoftCut, Integrates) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	config->revLimitHoldP = 0;
	config->revLimitHoldI = 400;
	float first = softCutAt(lm, 6950);
	for (int i = 0; i < 20; i++) {
		softCutAt(lm, 6950);
	}
	EXPECT_GT(lm.getRevLimitSoftCutRatio(), first);
	EXPECT_GT(lm.getRevLimitSoftCutIntegral(), 0);
	// dropping below the window resets
	softCutAt(lm, 5000);
	EXPECT_FLOAT_EQ(0, lm.getRevLimitSoftCutIntegral());
}

TEST(RevLimitSoftCut, FollowsTheCoolantLimit) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	LimpManager lm;
	setupSoftCut();
	config->revLimitHoldP = 0;
	engineConfiguration->useCltBasedRpmLimit = true;
	for (size_t i = 0; i < efi::size(config->cltRevLimitRpmBins); i++) {
		config->cltRevLimitRpmBins[i] = i * 20;
		config->cltRevLimitRpm[i] = 5000;
	}
	Sensor::setMockValue(SensorType::Clt, 40);
	// limit 5000 -> hold 4900, window from 4600
	EXPECT_NEAR(0.40f, softCutAt(lm, 4900), 1e-4);
	EXPECT_FLOAT_EQ(0, softCutAt(lm, 4500));
}

TEST(RevLimitSoftCut, SumsIntoHardLimiterWithItsPattern) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupSoftCut();
	config->revLimitCutPattern = LCP_EVEN;
	config->launchCutPattern = LCP_EVEN_ROTATING;
	engineConfiguration->launchControlEnabled = false;
	auto lm = getLimpManager();
	advanceTimeUs(5000);
	lm->updateState(7000, getTimeNowNt());
	engine->engineState.updateSparkSkip();
	EXPECT_NEAR(0.65f, engine->hardSparkLimiter.getTargetSkipRatio(), 1e-4);
	EXPECT_EQ(LCP_EVEN, engine->hardSparkLimiter.getPattern());
	EXPECT_NEAR(65, engine->engineState.revLimitSoftCut, 1e-2);
}

TEST(RevLimitSoftCut, LaunchPatternWinsOverRevLimiter) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	setupSoftCut();
	config->revLimitCutPattern = LCP_EVEN;
	config->launchCutPattern = LCP_EVEN_ROTATING;
	engineConfiguration->launchControlEnabled = true;
	engineConfiguration->launchActivationMode = ALWAYS_ACTIVE_LAUNCH;
	engineConfiguration->launchSpeedThreshold = 0;
	engineConfiguration->launchTpsThreshold = 10;
	engineConfiguration->launchSparkCutEnable = true;
	engineConfiguration->launchRpm = 6000;
	Sensor::setMockValue(SensorType::DriverThrottleIntent, 50);
	Sensor::setMockValue(SensorType::Rpm, 7000);
	engine->launchController.update();
	auto lm = getLimpManager();
	advanceTimeUs(5000);
	lm->updateState(7000, getTimeNowNt());
	engine->engineState.updateSparkSkip();
	EXPECT_EQ(LCP_EVEN_ROTATING, engine->hardSparkLimiter.getPattern());
}
