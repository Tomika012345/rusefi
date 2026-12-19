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
		return;
	}

	const float rpm = Sensor::getOrZero(SensorType::Rpm);
	const LaunchCondition launchCondition = calculateLaunchCondition(rpm);
	isLaunchCondition = (launchCondition == LaunchCondition::Launch);
	isPreLaunchCondition = (launchCondition == LaunchCondition::PreLaunch);

	//and still recalculate in case user changed the values
	const bool hold = isRpmHoldWanted();
	// [tag:launch_rpm_hold] with the hold, the full spark and fuel cut moves up by the margin
	retardThresholdRpm = engineConfiguration->launchRpm + (hold ? config->launchRpmHoldHardCutMargin : 0);

	if (hold) {
		const efitick_t nowNt = getTimeNowNt();
		float dt = 0;
		if (m_holdWasActive) {
			dt = m_holdTimer.getElapsedSecondsAndReset(nowNt);
		} else {
			m_holdTimer.reset(nowNt);
			m_hold.reset();
		}
		m_holdWasActive = true;
		sparkSkipRatio = m_hold.update(rpm, engineConfiguration->launchRpm, calculateOpenLoopRampRatio(rpm),
			getLaunchRpmHoldParams(), dt);
	} else {
		if (m_holdWasActive) {
			m_hold.reset();
		}
		m_holdWasActive = false;
		sparkSkipRatio = calculateSparkSkipRatio(rpm);
	}
	isLaunchRpmHoldActive = hold;
	launchRpmHoldCut = hold ? sparkSkipRatio * 100 : 0;
	launchRpmHoldIntegral = m_hold.getIntegral() * 100;
}

bool LaunchControlBase::isRpmHoldWanted() const {
	return engineConfiguration->launchControlEnabled && engineConfiguration->launchSparkCutEnable
		&& config->launchRpmHoldEnabled && (isLaunchCondition || isPreLaunchCondition);
}

bool LaunchControlBase::isIgnitionCutActive() const {
	return engineConfiguration->launchControlEnabled && engineConfiguration->launchSparkCutEnable && sparkSkipRatio > 0;
}

LaunchRpmHoldController::Params getLaunchRpmHoldParams() {
	return {
		(float)config->launchRpmHoldP,
		(float)config->launchRpmHoldI,
		(float)config->launchRpmHoldMaxCut,
		(float)config->launchRpmHoldHardCutMargin,
	};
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

float LaunchControlBase::calculateOpenLoopRampRatio(const float rpm) const {
	const int launchRpm = engineConfiguration->launchRpm;
	const int sparkSkipStartRpm = launchRpm - engineConfiguration->launchRpmWindow;
	if (rpm < sparkSkipStartRpm) {
		return 0;
	}
	const float initialIgnitionCutRatio = engineConfiguration->initialIgnitionCutPercent / 100.0f;
	const int sparkSkipEndRpm = launchRpm - engineConfiguration->launchCorrectionsEndRpm;
	const float finalIgnitionCutRatio = engineConfiguration->finalIgnitionCutPercentBeforeLaunch / 100.0f;
	return interpolateClamped(sparkSkipStartRpm, initialIgnitionCutRatio, sparkSkipEndRpm, finalIgnitionCutRatio, rpm);
}

float LaunchControlBase::calculateSparkSkipRatio(const float rpm) const {
	float result = 0.0f;
	if (engineConfiguration->launchControlEnabled && engineConfiguration->launchSparkCutEnable) {
		if (isLaunchCondition) {
			result = 1.0f;
		} else if (isPreLaunchCondition) {
			result = calculateOpenLoopRampRatio(rpm);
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

void SoftSparkLimiter::setPattern(launchCutPattern_e p_pattern) {
	if (!allowHardCut) {
		// [tag:launch_cut_pattern] the soft limiter keeps its random no-two-in-a-row behaviour
		return;
	}
	if (p_pattern != pattern) {
		evenAccumulator = 0;
		std::fill(std::begin(slotSkips), std::end(slotSkips), 0);
	}
	pattern = p_pattern;
}

bool SoftSparkLimiter::shouldSkip(size_t firingSlot)  {
	if (targetSkipRatio == 0 || (!allowHardCut && wasJustSkipped)) {
		wasJustSkipped = false;
		if (targetSkipRatio == 0) {
			evenAccumulator = 0;
		}
		return false;
	}

	if (allowHardCut && (pattern == LCP_EVEN || pattern == LCP_EVEN_ROTATING)) {
		wasJustSkipped = evenSkip(firingSlot);
		return wasJustSkipped;
	}

	float random = tinymt32_generate_float(&tinymt);
	wasJustSkipped = random < (allowHardCut ? 1 : 2) * targetSkipRatio;
	return wasJustSkipped;
}

/**
 * [tag:launch_cut_pattern] Even: an accumulator gains the ratio on every spark and skips each time it reaches
 * one, so skips are evenly spaced. At ratios that are multiples of 1/cylinders that always hits the same
 * cylinders. Even rotating counts skips per firing slot and moves a skip on to the next spark while the
 * chosen slot is rotationImbalanceLimit skips ahead of the least-skipped one.
 */
bool SoftSparkLimiter::evenSkip(size_t firingSlot) {
	if (targetSkipRatio >= 1) {
		return true;
	}
	evenAccumulator += targetSkipRatio;
	if (evenAccumulator < 1) {
		return false;
	}
	if (pattern == LCP_EVEN_ROTATING) {
		size_t cylinders = engineConfiguration->cylindersCount;
		if (cylinders < 1) {
			cylinders = 1;
		}
		if (cylinders > MAX_CYLINDER_COUNT) {
			cylinders = MAX_CYLINDER_COUNT;
		}
		const size_t slot = firingSlot % cylinders;
		uint16_t least = slotSkips[0];
		for (size_t i = 1; i < cylinders; i++) {
			if (slotSkips[i] < least) {
				least = slotSkips[i];
			}
		}
		if (slotSkips[slot] - least >= rotationImbalanceLimit) {
			// keep the accumulated skip for the next spark
			return false;
		}
		slotSkips[slot]++;
		if (least > 0) {
			for (size_t i = 0; i < cylinders; i++) {
				slotSkips[i] -= least;
			}
		}
	}
	evenAccumulator -= 1;
	return true;
}

void initLaunchControl() {
    tinymt32_init(&tinymt, 1345135);
}

#endif /* EFI_LAUNCH_CONTROL */
