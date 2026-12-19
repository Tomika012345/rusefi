/**
 * @file launch_rpm_hold.cpp
 *
 * [tag:launch_rpm_hold] See launch_rpm_hold.h
 */

#include "pch.h"

#include "launch_rpm_hold.h"

// Longest step the integral trusts; longer gaps (stalls, first call) only use P and feed-forward.
static constexpr float maxIntegralStepSeconds = 0.1f;

void LaunchRpmHoldController::reset() {
	m_integral = 0;
	m_output = 0;
}

float LaunchRpmHoldController::update(float rpm, float target, float feedForward, const Params& params, float dtSeconds) {
	const float maxCut = clampF(0, params.maxCutPercent / 100, 1);
	const float error = rpm - target;

	if (error > params.marginRpm) {
		// full cut; keep the integral so the hold resumes where it was
		m_output = 1;
		return m_output;
	}

	const float proportional = params.pPercent / 100 * error / 100;
	const float unclamped = feedForward + proportional + m_integral;

	const bool validStep = dtSeconds > 0 && dtSeconds <= maxIntegralStepSeconds;
	const bool nearTarget = error >= -params.marginRpm;
	const bool saturatedHigh = unclamped >= maxCut && error > 0;
	const bool saturatedLow = unclamped <= 0 && error < 0;
	if (validStep && nearTarget && !saturatedHigh && !saturatedLow) {
		m_integral += params.iPercent / 100 * error / 100 * dtSeconds;
		m_integral = clampF(-maxCut, m_integral, maxCut);
	}

	m_output = clampF(0, feedForward + proportional + m_integral, maxCut);
	return m_output;
}
