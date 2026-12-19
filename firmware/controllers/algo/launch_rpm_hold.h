/**
 * @file launch_rpm_hold.h
 *
 * [tag:launch_rpm_hold] Shared PI controller that turns RPM error into a spark skip ratio.
 * Launch, rolling launch and the rev limiter soft cut each feed it their own target and feed-forward:
 *
 *   cut = clamp(ff + P/100 * (rpm - target)/100 + I, 0, maxCut)
 *
 * The integral only moves while RPM is within the margin below target or above it, never further into a
 * saturated output, and stays within +/- maxCut. Above target + margin the controller asks for a 100% cut and
 * keeps its integral.
 */

#pragma once

class LaunchRpmHoldController {
public:
	struct Params {
		// cut % per 100 rpm of error
		float pPercent;
		// cut % per second per 100 rpm of error
		float iPercent;
		// largest closed-loop cut, %
		float maxCutPercent;
		// full cut above target + margin, rpm
		float marginRpm;
	};

	/**
	 * @param feedForward open-loop cut ratio 0..1 added before the PI terms
	 * @param dtSeconds time since the previous update; the integral is skipped for invalid steps
	 * @return spark skip ratio 0..1
	 */
	float update(float rpm, float target, float feedForward, const Params& params, float dtSeconds);
	void reset();

	// Integral term as a ratio (0.1 = 10 % cut)
	float getIntegral() const {
		return m_integral;
	}

	float getOutput() const {
		return m_output;
	}

private:
	float m_integral = 0;
	float m_output = 0;
};
