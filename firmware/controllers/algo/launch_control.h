/*
 * @file launch_control.h
 *
 * @date Mar 23, 2020
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#pragma once

#include "launch_control_state_generated.h"
#include "efi_pid.h"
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
	// [tag:launch_pid] Relative timing retard (deg) requested by the launch retard PID, 0 when inactive
	float getPidTimingRetard() const;

private:
	bool isLaunchRpmRetardCondition() const;
	void updatePid(float rpm);
	void resetPid();

	Pid m_retardPid;
	Pid m_cutPid;
	Timer m_pidTimer;
	bool m_pidWasActive = false;

	float calculateSparkSkipRatio(float rpm) const;


	float sparkSkipRatio = 0.0f;
};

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
	 * @param firingIndex position of this spark in the firing order (0 = first cylinder to fire),
	 *                    used by the Rolling and Paired patterns [tag:spark_cut_pattern]
	 */
	bool shouldSkip(size_t firingIndex = 0);
private:
	bool patternSkip(size_t firingIndex);
	void startCycle(size_t cylinders);

    const bool allowHardCut;
	bool wasJustSkipped = false;
	float targetSkipRatio = 0;
	// Rolling / Paired state: sparks to skip in the current engine cycle, as bits by firing index
	uint32_t cutMask = 0;
	size_t rotation = 0;
	float cycleAccumulator = 0;
	int lastFiringIndex = -1;
};
