/*
 * @file launch_control.h
 *
 * @date Mar 23, 2020
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#pragma once

#include "launch_control_state_generated.h"
#include "launch_rpm_hold.h"
#include <rusefi/timer.h>

void initLaunchControl();

enum class LaunchCondition {
	PreLaunch,
	Launch,
	NotMet
};

class LaunchControlBase : public launch_control_state_s {
public:
	LaunchControlBase();
	// Update the state of the launch control system
	void update();

  float getFuelCoefficient() const;
	bool isInsideSpeedCondition() const;
	bool isInsideTpsCondition() const;
	bool isInsideSwitchCondition();
	LaunchCondition calculateRPMLaunchCondition(float rpm);
	LaunchCondition calculateLaunchCondition(float rpm);

	bool isLaunchSparkRpmRetardCondition() const;
	bool isLaunchFuelRpmRetardCondition() const;
	// True while any two-step activity is in progress: pre-launch spark skip window or full launch
	bool isLaunchOrPreLaunchCondition() const;
	bool ownsSharedTrigger() const;

	float getSparkSkipRatio() const { return sparkSkipRatio; }
	// [tag:launch_cut_pattern] Launch is cutting ignition (open-loop ramp or RPM hold), so its pattern applies
	bool isIgnitionCutActive() const;
	// The open-loop initial-to-final cut ramp; also the hold's feed-forward
	float calculateOpenLoopRampRatio(float rpm) const;

private:
	bool isLaunchRpmRetardCondition() const;

	float calculateSparkSkipRatio(float rpm) const;
	bool isRpmHoldWanted() const;

	float sparkSkipRatio = 0.0f;
	LaunchRpmHoldController m_hold;
	Timer m_holdTimer;
	bool m_holdWasActive = false;
};

// [tag:launch_rpm_hold] Gains shared by launch and rolling launch
LaunchRpmHoldController::Params getLaunchRpmHoldParams();

/**
 * See also SoftLimiterSandbox.java
 */
class SoftSparkLimiter {
public:
    SoftSparkLimiter(bool p_allowHardCut);
	/**
	 * targetSkipRatio of '0' means 'do not skip', would always return false
	 */
	void updateTargetSkipRatio(
		float luaSoftSparkSkip,
		float tractionControlSparkSkip,
		float launchOrShiftTorqueReductionControllerSparkSkipRatio = 0.0f
	);
	[[nodiscard]] float getTargetSkipRatio() const { return targetSkipRatio; }

	/**
	 * [tag:launch_cut_pattern] Pattern for the next sparks; the soft limiter ignores it and stays Random.
	 */
	void setPattern(launchCutPattern_e pattern);
	[[nodiscard]] launchCutPattern_e getPattern() const { return pattern; }
	/**
	 * @param firingSlot firing-order position of this spark, used by Even rotating
	 */
	bool shouldSkip(size_t firingSlot = 0);
	// Even rotating moves a skip on once a cylinder has this many more skips than the least-skipped one
	static constexpr uint16_t rotationImbalanceLimit = 8;
private:
	bool evenSkip(size_t firingSlot);

    const bool allowHardCut;
	bool wasJustSkipped = false;
	float targetSkipRatio = 0;
	launchCutPattern_e pattern = LCP_RANDOM;
	float evenAccumulator = 0;
	uint16_t slotSkips[MAX_CYLINDER_COUNT] = {};
};
