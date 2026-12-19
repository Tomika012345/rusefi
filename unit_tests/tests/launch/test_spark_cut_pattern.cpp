// [tag:spark_cut_pattern] Rolling and Paired spark cut patterns of the soft/hard spark limiters.

#include "pch.h"

#include "launch_control.h"

#include <array>

namespace {

/** Runs whole engine cycles in firing order; returns how often each firing position was skipped. */
std::array<int, 12> run(SoftSparkLimiter& dut, size_t cylinders, int cycles, std::array<std::array<bool, 12>, 64>* perCycle = nullptr) {
	std::array<int, 12> skipped{};
	for (int cycle = 0; cycle < cycles; cycle++) {
		for (size_t i = 0; i < cylinders; i++) {
			bool skip = dut.shouldSkip(i);
			if (skip) {
				skipped[i]++;
			}
			if (perCycle != nullptr && cycle < 64) {
				(*perCycle)[cycle][i] = skip;
			}
		}
	}
	return skipped;
}

int total(const std::array<int, 12>& a) {
	int n = 0;
	for (int v : a) {
		n += v;
	}
	return n;
}

} // namespace

TEST(SparkCutPattern, RollingSpreadsCutsOverAllCylinders) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->sparkCutPattern = SCP_ROLLING;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.25f);

	std::array<std::array<bool, 12>, 64> cycles{};
	auto skipped = run(dut, 4, 8, &cycles);
	// one cut per cycle, every cylinder twice over 8 cycles
	EXPECT_EQ(8, total(skipped));
	for (int i = 0; i < 4; i++) {
		EXPECT_EQ(2, skipped[i]) << "cylinder at firing position " << i;
	}
	// never the same cylinder in two cycles in a row
	for (int c = 1; c < 8; c++) {
		for (int i = 0; i < 4; i++) {
			EXPECT_FALSE(cycles[c][i] && cycles[c - 1][i]) << "cycle " << c << " position " << i;
		}
	}
}

TEST(SparkCutPattern, RollingHalfCutNeverSkipsNeighbours) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 6;
	engineConfiguration->sparkCutPattern = SCP_ROLLING;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.5f);

	std::array<std::array<bool, 12>, 64> cycles{};
	auto skipped = run(dut, 6, 12, &cycles);
	EXPECT_EQ(36, total(skipped));
	for (int c = 0; c < 12; c++) {
		for (int i = 1; i < 6; i++) {
			EXPECT_FALSE(cycles[c][i] && cycles[c][i - 1]) << "cycle " << c << " position " << i;
		}
	}
}

TEST(SparkCutPattern, FractionalRatioAveragesOut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->sparkCutPattern = SCP_ROLLING;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.3f);

	// 0.3 × 4 = 1.2 cuts per cycle: 12 over 10 cycles
	EXPECT_EQ(12, total(run(dut, 4, 10)));
}

TEST(SparkCutPattern, PairedCutsCylindersThreeSixtyDegreesApart) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->sparkCutPattern = SCP_PAIRED;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.5f);

	std::array<std::array<bool, 12>, 64> cycles{};
	auto skipped = run(dut, 4, 6, &cycles);
	EXPECT_EQ(12, total(skipped));
	for (int c = 0; c < 6; c++) {
		// firing positions k and k + 2 are cut together, one pair per cycle
		EXPECT_EQ(cycles[c][0], cycles[c][2]) << "cycle " << c;
		EXPECT_EQ(cycles[c][1], cycles[c][3]) << "cycle " << c;
		EXPECT_NE(cycles[c][0], cycles[c][1]) << "cycle " << c;
	}
	// the pairs take turns
	EXPECT_NE(cycles[0][0], cycles[1][0]);
}

TEST(SparkCutPattern, PairedOddCylinderCountFallsBackToRolling) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 5;
	engineConfiguration->sparkCutPattern = SCP_PAIRED;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.2f);

	auto skipped = run(dut, 5, 10);
	EXPECT_EQ(10, total(skipped));
	for (int i = 0; i < 5; i++) {
		EXPECT_EQ(2, skipped[i]);
	}
}

TEST(SparkCutPattern, FullAndNoCut) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->sparkCutPattern = SCP_ROLLING;
	SoftSparkLimiter dut(true);

	dut.updateTargetSkipRatio(0, 0, 1.0f);
	EXPECT_EQ(16, total(run(dut, 4, 4)));

	dut.updateTargetSkipRatio(0, 0, 0);
	EXPECT_EQ(0, total(run(dut, 4, 4)));
}

TEST(SparkCutPattern, MissedEventStillStartsANewCycle) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	engineConfiguration->cylindersCount = 4;
	engineConfiguration->sparkCutPattern = SCP_ROLLING;
	SoftSparkLimiter dut(true);
	dut.updateTargetSkipRatio(0, 0, 0.25f);

	// firing position 0 never asks (e.g. skipped earlier by another limiter): wrap-around still counts cycles
	int skipped = 0;
	for (int cycle = 0; cycle < 12; cycle++) {
		for (size_t i = 1; i < 4; i++) {
			skipped += dut.shouldSkip(i) ? 1 : 0;
		}
	}
	// one cut per cycle lands on position 0 every fourth cycle and is never asked for: 9 of 12
	EXPECT_EQ(9, skipped);
}

TEST(SparkCutPattern, RandomStaysDefault) {
	EngineTestHelper eth(engine_type_e::TEST_ENGINE);
	EXPECT_EQ(SCP_RANDOM, engineConfiguration->sparkCutPattern);
}
