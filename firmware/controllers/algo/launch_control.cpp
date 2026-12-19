/*
 * @file launch_control.cpp
 *
 *  @date 10. sep. 2019
 *      Author: Ola Ruud
 *      Rework: Patryk Chmura
 */

#include "pch.h"

#if EFI_LAUNCH_CONTROL
#include "boost_control.h"
#include "launch_control.h"
#include "engine_state.h"
#include "tinymt32.h" // TL,DR: basic implementation of 'random'
#include "gppwm_channel_reader.h"

/**
 * We can have active condition from switch or from clutch.
 * In case we are dependent on VSS we just return true.
 */
bool LaunchControlBase::isInsideSwitchCondition() {
	isSwitchActivated = engineConfiguration->launchActivationMode == SWITCH_INPUT_LAUNCH;
	isClutchActivated = engineConfiguration->launchActivationMode == CLUTCH_INPUT_LAUNCH;
	isBrakePedalActivated = engineConfiguration->launchActivationMode == STOP_INPUT_LAUNCH;

	if (isSwitchActivated) {
#if !EFI_SIMULATOR
		if (isBrainPinValid(engineConfiguration->launchActivatePin)) {
			launchActivatePinState = efiReadPin(engineConfiguration->launchActivatePin, engineConfiguration->launchActivatePinMode);
		}
#endif // EFI_PROD_CODE
		return launchActivatePinState;
	} else if (isClutchActivated) {
		return getClutchDownState();
	} else if (isBrakePedalActivated) {
		return getBrakePedalState();
	} else if (engineConfiguration->launchActivationMode == LUA_LAUNCH) {
		return luaLaunchState;
	} else {
		// ALWAYS_ACTIVE_LAUNCH
		return true;
	}
}

/**
 * Returns True when Vehicle speed ALLOWS launch control
 */
bool LaunchControlBase::isInsideSpeedCondition() const {
	if (engineConfiguration->launchSpeedThreshold == 0) {
		return true; // allow launch, speed does not matter
	}

	auto speed = Sensor::get(SensorType::VehicleSpeed);
	return speed.Valid && engineConfiguration->launchSpeedThreshold > speed.Value;
}

/**
 * Returns false if TPS is invalid or TPS > preset threshold
 */
bool LaunchControlBase::isInsideTpsCondition() const {
	auto tps = Sensor::get(SensorType::DriverThrottleIntent);

	// Disallow launch without valid TPS
	if (!tps.Valid) {
		return false;
	}

    // todo: should this be 'launchTpsThreshold <= tps.Value' so that nicely calibrated TPS of zero does not prevent launch?
	return engineConfiguration->launchTpsThreshold < tps.Value;
}

LaunchCondition LaunchControlBase::calculateRPMLaunchCondition(const float rpm) {
	if ((engineConfiguration->launchActivationMode == SWITCH_INPUT_LAUNCH)
		&& (engineConfiguration->torqueReductionActivationMode == LAUNCH_BUTTON)
		&& engineConfiguration->torqueReductionEnabled
		&& (engineConfiguration->torqueReductionArmingRpm <= rpm)
	) {
		// We need perform Shift Torque Reduction stuff (see
		// https://github.com/rusefi/rusefi/issues/5608#issuecomment-2391500472 and
		// https://github.com/rusefi/rusefi/issues/5608#issuecomment-2391772899 for details)
		return LaunchCondition::NotMet;
	}

	const int launchRpm = engineConfiguration->launchRpm;
	const int preLaunchRpm = launchRpm - engineConfiguration->launchRpmWindow;
	if (rpm < preLaunchRpm) {
		return LaunchCondition::NotMet;
	} else if (launchRpm <= rpm) {
		return LaunchCondition::Launch;
	} else {
		return LaunchCondition::PreLaunch;
	}
}

LaunchCondition LaunchControlBase::calculateLaunchCondition(const float rpm) {
	const LaunchCondition currentRpmLaunchCondition = calculateRPMLaunchCondition(rpm);

	const bool rawSwitchCondition = isInsideSwitchCondition();
	if (engineConfiguration->launchRpmThreshold > 0) {
		if (!rawSwitchCondition) {
			isLaunchLatched = false;
		} else if (!activateSwitchCondition) {
			isLaunchLatched = (rpm <= engineConfiguration->launchRpmThreshold);
		}
	} else {
		isLaunchLatched = rawSwitchCondition;
	}
	activateSwitchCondition = rawSwitchCondition;

	rpmLaunchCondition = (currentRpmLaunchCondition == LaunchCondition::Launch);
	rpmPreLaunchCondition = (currentRpmLaunchCondition == LaunchCondition::PreLaunch);
	speedCondition = isInsideSpeedCondition();
	tpsCondition = isInsideTpsCondition();

	if(speedCondition && isLaunchLatched && tpsCondition) {
		return currentRpmLaunchCondition;
	} else {
		return LaunchCondition::NotMet;
	}
}

bool LaunchControlBase::ownsSharedTrigger() const {
	// SWITCH_INPUT_LAUNCH + LAUNCH_BUTTON already has its own RPM-based guard in
	// calculateRPMLaunchCondition() that doesn't touch the latch, so it's excluded here.
	const bool sameTrigger =
		engineConfiguration->launchActivationMode == CLUTCH_INPUT_LAUNCH
		&& engineConfiguration->torqueReductionActivationMode == TORQUE_REDUCTION_CLUTCH_DOWN_SWITCH;

	return sameTrigger
		&& engineConfiguration->launchControlEnabled
		&& engineConfiguration->launchRpmThreshold > 0
		&& isLaunchLatched;
}

LaunchControlBase::LaunchControlBase() {
	launchActivatePinState = false;
	isPreLaunchCondition = false;
	isLaunchCondition = false;
}

float LaunchControlBase::getFuelCoefficient() const {
    return 1 + (isLaunchCondition && engineConfiguration->launchControlEnabled ? engineConfiguration->launchFuelAdderPercent / 100.0f : 0);
}

void LaunchControlBase::update() {
	if (!engineConfiguration->launchControlEnabled) {
		isLaunchCondition = false;
		isPreLaunchCondition = false;
		isLaunchLatched = false;
		activateSwitchCondition = false;
		sparkSkipRatio = 0;
		resetPid();
		return;
	}

	const float rpm = Sensor::getOrZero(SensorType::Rpm);
	const LaunchCondition launchCondition = calculateLaunchCondition(rpm);
	isLaunchCondition = (launchCondition == LaunchCondition::Launch);
	isPreLaunchCondition = (launchCondition == LaunchCondition::PreLaunch);

	if (engineConfiguration->launchPidEnabled) {
		// [tag:launch_pid] in closed-loop mode the hard cut is only a safety net above the PID targets
		retardThresholdRpm = engineConfiguration->launchPidHardCutRpmOffset > 0
			? engineConfiguration->launchRpm + engineConfiguration->launchPidHardCutRpmOffset
			: INT32_MAX;
		updatePid(rpm);
		sparkSkipRatio = engineConfiguration->launchSparkCutEnable ? launchPidCutPercent / 100.0f : 0;
		return;
	}
	resetPid();

	//and still recalculate in case user changed the values
	retardThresholdRpm = engineConfiguration->launchRpm;

	sparkSkipRatio = calculateSparkSkipRatio(rpm);
}

void LaunchControlBase::resetPid() {
	if (m_pidWasActive) {
		m_retardPid.reset();
		m_cutPid.reset();
	}
	m_pidWasActive = false;
	isLaunchPidActive = false;
	launchPidRetard = 0;
	launchPidCutPercent = 0;
}

/**
 * [tag:launch_pid] Closed-loop launch: retard first, then cut.
 * Both loops run while the launch switch/speed/TPS gates hold and RPM is inside the launch window.
 * The retard loop targets Launch RPM; the cut loop targets Launch RPM + launchPidCutRpmOffset,
 * so ignition cut is only added when timing retard alone cannot hold the engine speed.
 */
void LaunchControlBase::updatePid(float rpm) {
	if (!(isLaunchCondition || isPreLaunchCondition)) {
		resetPid();
		return;
	}

	const efitick_t nowNt = getTimeNowNt();
	if (!m_pidWasActive) {
		m_retardPid.initPidClass(&engineConfiguration->launchRetardPid);
		m_cutPid.initPidClass(&engineConfiguration->launchCutPid);
		m_retardPid.conditionalIntegration = true;
		m_cutPid.conditionalIntegration = true;
		m_retardPid.reset();
		m_cutPid.reset();
		m_pidTimer.reset(nowNt);
		m_pidWasActive = true;
	}

	// first call after activation uses the nominal fast callback period
	float dTime = m_pidTimer.getElapsedSecondsAndReset(nowNt);
	if (!(dTime > 0.0005f) || dTime > 0.1f) {
		dTime = 0.005f;
	}

	const float retardTarget = engineConfiguration->launchRpm;
	const float cutTarget = retardTarget + engineConfiguration->launchPidCutRpmOffset;

	// Pid computes (target - input): pass RPM as 'target' so that overshoot gives a positive output
	launchPidRetard = maxF(0, m_retardPid.getOutput(rpm, retardTarget, dTime));
	launchPidCutPercent = clampF(0, m_cutPid.getOutput(rpm, cutTarget, dTime), 100);
	isLaunchPidActive = true;
}

float LaunchControlBase::getPidTimingRetard() const {
	return (engineConfiguration->launchControlEnabled && engineConfiguration->launchPidEnabled && isLaunchPidActive)
		? launchPidRetard
		: 0;
}

bool LaunchControlBase::isLaunchRpmRetardCondition() const {
	return isLaunchCondition && engineConfiguration->launchControlEnabled && (retardThresholdRpm < Sensor::getOrZero(SensorType::Rpm));
}

bool LaunchControlBase::isLaunchOrPreLaunchCondition() const {
	return engineConfiguration->launchControlEnabled && (isLaunchCondition || isPreLaunchCondition);
}

bool LaunchControlBase::isLaunchSparkRpmRetardCondition() const {
	return isLaunchRpmRetardCondition() && engineConfiguration->launchSparkCutEnable;
}

bool LaunchControlBase::isLaunchFuelRpmRetardCondition() const {
	return isLaunchRpmRetardCondition() && engineConfiguration->launchFuelCutEnable;
}

float LaunchControlBase::calculateSparkSkipRatio(const float rpm) const {
	float result = 0.0f;
	if (engineConfiguration->launchControlEnabled && engineConfiguration->launchSparkCutEnable) {
		if (isLaunchCondition) {
			result = 1.0f;
		} else if (isPreLaunchCondition) {
			const int launchRpm = engineConfiguration->launchRpm;
			const int sparkSkipStartRpm = launchRpm - engineConfiguration->launchRpmWindow;
			if (sparkSkipStartRpm <= rpm) {
				const float initialIgnitionCutRatio = engineConfiguration->initialIgnitionCutPercent / 100.0f;
				const int sparkSkipEndRpm = launchRpm - engineConfiguration->launchCorrectionsEndRpm;
				const float finalIgnitionCutRatio = engineConfiguration->finalIgnitionCutPercentBeforeLaunch / 100.0f;
				result = interpolateClamped(sparkSkipStartRpm, initialIgnitionCutRatio, sparkSkipEndRpm, finalIgnitionCutRatio, rpm);
			}
		}
	}
	return result;
}

SoftSparkLimiter::SoftSparkLimiter(const bool p_allowHardCut)
	: allowHardCut(p_allowHardCut) {
#if EFI_UNIT_TEST
    initLaunchControl();
#endif // EFI_UNIT_TEST
}

void SoftSparkLimiter::updateTargetSkipRatio(
	const float luaSparkSkip,
	const float tractionControlSparkSkip,
	const float launchOrShiftTorqueReductionControllerSparkSkipRatio
) {
	targetSkipRatio = luaSparkSkip;
	if (engineConfiguration->useHardSkipInTraction) {
		if (allowHardCut) {
			targetSkipRatio += tractionControlSparkSkip / 100.0f;
		}
	} else if (!allowHardCut) {
		targetSkipRatio += tractionControlSparkSkip / 100.0f;
	}

	if (allowHardCut) {
		/*
		 * We are applying launch controller spark skip ratio only for hard skip limiter (see
		 * https://github.com/rusefi/rusefi/issues/6566#issuecomment-2153149902).
		 */
		targetSkipRatio += launchOrShiftTorqueReductionControllerSparkSkipRatio;
	}
}

static tinymt32_t tinymt;

bool SoftSparkLimiter::shouldSkip(size_t firingIndex)  {
	if (targetSkipRatio == 0) {
		wasJustSkipped = false;
		cycleAccumulator = 0;
		lastFiringIndex = -1;
		return false;
	}
	if (engineConfiguration->sparkCutPattern != SCP_RANDOM) {
		return patternSkip(firingIndex);
	}
	if (!allowHardCut && wasJustSkipped) {
		wasJustSkipped = false;
		return false;
	}

	float random = tinymt32_generate_float(&tinymt);
	wasJustSkipped = random < (allowHardCut ? 1 : 2) * targetSkipRatio;
	return wasJustSkipped;
}

/**
 * [tag:spark_cut_pattern] A new engine cycle starts when the firing index does not move forward.
 * The cuts of a cycle come from an accumulator, so a 30 % request averages 30 % over cycles instead of
 * rounding per cycle; they are spread evenly over the cycle and the start rotates by one each cycle.
 */
bool SoftSparkLimiter::patternSkip(size_t firingIndex) {
	size_t cylinders = engineConfiguration->cylindersCount;
	if (cylinders < 1) {
		cylinders = 1;
	}
	if (cylinders > 32) {
		cylinders = 32;
	}
	firingIndex %= cylinders;
	if (lastFiringIndex < 0 || static_cast<int>(firingIndex) <= lastFiringIndex) {
		startCycle(cylinders);
	}
	lastFiringIndex = static_cast<int>(firingIndex);
	wasJustSkipped = ((cutMask >> firingIndex) & 1u) != 0;
	return wasJustSkipped;
}

void SoftSparkLimiter::startCycle(size_t cylinders) {
	const bool paired = engineConfiguration->sparkCutPattern == SCP_PAIRED && cylinders >= 2 && cylinders % 2 == 0;
	// Paired works on cylinder pairs 360 degrees apart: firing positions k and k + cylinders / 2
	const size_t slots = paired ? cylinders / 2 : cylinders;
	const float ratio = clampF(0, targetSkipRatio, 1);

	cycleAccumulator += ratio * slots;
	size_t cuts = static_cast<size_t>(cycleAccumulator);
	if (cuts >= slots) {
		cuts = slots;
		cycleAccumulator = 0;
	} else {
		cycleAccumulator -= cuts;
	}
	rotation = (rotation + 1) % slots;

	cutMask = 0;
	for (size_t j = 0; j < cuts; j++) {
		const size_t slot = (rotation + j * slots / cuts) % slots;
		cutMask |= 1u << slot;
		if (paired) {
			cutMask |= 1u << (slot + slots);
		}
	}
}

void initLaunchControl() {
    tinymt32_init(&tinymt, 1345135);
}

#endif /* EFI_LAUNCH_CONTROL */
