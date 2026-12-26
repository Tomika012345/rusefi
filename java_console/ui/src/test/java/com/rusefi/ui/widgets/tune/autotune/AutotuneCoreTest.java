package com.rusefi.ui.widgets.tune.autotune;

import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AutotuneCoreTest {
    static final double[] RPM = {800, 1500, 2200, 3000, 3800, 4600, 5400, 6200};
    static final double[] LOAD = {20, 30, 40, 50, 60, 70, 85, 100};

    static final class Rig {
        final VeLearner learner;
        final AutotuneSession session;
        final EngineSimulator sim;
        final DelayTester tester;

        Rig(AutotuneSettings st, double startVe, long seed) {
            double[][] trueVe = EngineSimulator.naShape(RPM, LOAD);
            learner = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, startVe), 0, 200, st);
            sim = new EngineSimulator(RPM, LOAD, trueVe, seed);
            Roles roles = Roles.auto(EngineSimulator.RPM, EngineSimulator.MAP, EngineSimulator.LAMBDA, null,
                sim.step(0.001, (r, l) -> startVe, 1).keySet());
            session = new AutotuneSession(roles, st, learner, s -> 1.0);
            tester = new DelayTester(RPM, LOAD);
            session.setDelayTester(tester);
            session.setRunning(true);
        }

        double ecuVe(double rpm, double load) {
            double[][] v = learner.values();
            for (int r = 0; r < v.length; r++) {
                for (int c = 0; c < v[0].length; c++) {
                    v[r][c] *= tester.multiplier(r, c);
                }
            }
            return Grids.interpolate(RPM, LOAD, v, rpm, load);
        }

        void drive(double seconds) {
            double end = sim.time() + seconds;
            while (sim.time() < end) {
                // the rig writes instantly: a step's change reaches the engine on this step
                tester.markApplied(sim.time() + 0.02);
                Map<String, Double> m = sim.step(0.02, this::ecuVe, 1.0);
                session.process(new Sample(sim.time(), m, session.roles()));
            }
        }

        double errorAt(int r, int c) {
            return learner.value(r, c) / sim.trueVe(RPM[c], LOAD[r]) - 1;
        }
    }

    @Test
    void roughInConvergesOnTheSimulator() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.ROUGH_IN);
        Rig rig = new Rig(st, 60, 1);
        rig.drive(2 * (LOAD.length - 1) * (RPM.length * 4 + 1.5));
        int checked = 0;
        double worst = 0;
        for (int r = 0; r < LOAD.length - 1; r++) {
            for (int c = 0; c < RPM.length; c++) {
                // what the user sees as done must be right; weighted hits keep cells whose error the
                // neighbours hide in the interpolation from getting there [tag:weighted_hits]
                VeLearner.Status s = rig.learner.status(r, c);
                if (s == VeLearner.Status.TUNED || s == VeLearner.Status.AUTO_LOCKED) {
                    worst = Math.max(worst, Math.abs(rig.errorAt(r, c)));
                    checked++;
                }
            }
        }
        StringBuilder map = new StringBuilder();
        for (int r = LOAD.length - 1; r >= 0; r--) {
            for (int c = 0; c < RPM.length; c++) {
                map.append(String.format(java.util.Locale.ROOT, "%6.1f%s", rig.errorAt(r, c) * 100, isDone(rig.learner.status(r, c)) ? "*" : " "));
            }
            map.append('\n');
        }
        System.out.println(map);
        assertTrue(checked >= 40, "learned cells: " + checked + "\n" + map);
        assertTrue(worst < 0.05, "worst error " + worst + "\n" + map);
        // the top row was never driven; it changed only through smoothing, within the 50 % limit
        for (int c = 0; c < RPM.length; c++) {
            assertTrue(Math.abs(rig.learner.value(LOAD.length - 1, c) / 60 - 1) <= 0.5 + 1e-9);
        }
    }

    private static boolean isDone(VeLearner.Status s) {
        return s == VeLearner.Status.TUNED || s == VeLearner.Status.AUTO_LOCKED;
    }

    @Test
    void safeFirstDriveOnlyAddsFuelAndStaysWithin15Percent() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.SAFE_FIRST_DRIVE);
        Rig rig = new Rig(st, 75, 2);
        rig.drive(200);
        for (int r = 0; r < LOAD.length; r++) {
            for (int c = 0; c < RPM.length; c++) {
                double v = rig.learner.value(r, c);
                assertTrue(v >= 75 - 1e-9, "never leaner");
                assertTrue(v <= 75 * 1.15 + 1e-9, "within +15 %");
            }
        }
    }

    @Test
    void hitsCountFullyOnlyWhenCloseToTarget() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        st.crediting = AutotuneSettings.Crediting.NEAREST;
        st.direction = AutotuneSettings.Direction.BOTH;
        st.cellUpdateInterval = 1e9; // keep VE still: the samples' error stays what we feed
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 70), 0, 200, st);
        assertEquals(1, l.hitWeight(1.02), 1e-9);
        assertEquals(st.hitMinWeight, l.hitWeight(0.80), 1e-9);
        double mid = l.hitWeight(1.075);
        assertTrue(mid > st.hitMinWeight && mid < 1, "partial hit " + mid);

        double t = 0;
        for (int i = 0; i < 40; i++) {
            l.learn(t += 0.05, 2, 2, 1.20, 1); // 20 % lean
            l.learn(t += 0.05, 5, 5, 1.01, 1); // on target
        }
        assertEquals(l.weightSum(2, 2), l.weightSum(5, 5), 1e-9, "same evidence");
        assertEquals(40 * st.hitMinWeight, l.hitSum(2, 2), 1e-6);
        assertEquals(40, l.hitSum(5, 5), 1e-6);
        assertTrue(l.confidence(2, 2) < 0.1, "far-off samples barely build confidence");
        assertEquals(0.5, l.confidence(5, 5), 1e-6, "40 of 80 hits");
        assertEquals(1, l.evidence(2, 2), 1e-9, "the lean cell still corrects at full gain");
        assertNotEquals(VeLearner.Status.TUNED, l.status(5, 5), "needs the full hit count");

        // a saved session keeps its hits
        VeLearner back = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 70), 0, 200, st);
        back.importState(l.exportState());
        assertEquals(l.hitSum(2, 2), back.hitSum(2, 2), 1e-6);
        assertEquals(l.hitSum(5, 5), back.hitSum(5, 5), 1e-6);
    }

    @Test
    void lockedCellsNeverChangeAndDriftIsReported() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        st.autoLock = false;
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 70), 0, 200, st);
        List<String> warnings = new ArrayList<>();
        l.setListener(warnings::add);
        l.setLocked(Collections.singletonList(new int[]{3, 3}), true);
        double t = 0;
        for (int visit = 0; visit < 3; visit++) {
            for (int i = 0; i < 20; i++) {
                l.learn(t += 0.05, 3, 3, 1.06, 1);
            }
            l.finishVisit();
            assertEquals(70, l.value(3, 3));
        }
        assertEquals(VeLearner.Status.DRIFTING, l.status(3, 3));
        assertEquals(1, warnings.size());
    }

    @Test
    void singleOddVisitDoesNotTriggerDrift() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 70), 0, 200, st);
        l.setLocked(Collections.singletonList(new int[]{2, 2}), true);
        double t = 0;
        double[] visits = {1.06, 1.06, 1.0, 1.06};
        for (double f : visits) {
            for (int i = 0; i < 20; i++) {
                l.learn(t += 0.05, 2, 2, f, 1);
            }
            l.finishVisit();
        }
        assertNotEquals(VeLearner.Status.DRIFTING, l.status(2, 2));
    }

    @Test
    void undoAndRevert() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.ROUGH_IN);
        st.smoothRadiusCells = 0;
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 50), 0, 200, st);
        double t = 0;
        for (int i = 0; i < 400; i++) {
            l.learn(t += 0.05, 4, 4, 1.2, 1);
        }
        assertTrue(l.value(4, 4) > 55);
        double before = l.value(4, 4);
        assertTrue(l.undoLast());
        assertTrue(l.value(4, 4) < before);
        l.undoSince(t, 60);
        assertEquals(50, l.value(4, 4), 1e-9);

        Map<int[], Double> hand = new HashMap<>();
        hand.put(new int[]{1, 1}, 66.0);
        l.setValues(t, "Set value", hand);
        assertEquals(66, l.value(1, 1));
        l.revertAll(t + 1);
        assertEquals(50, l.value(1, 1));
        assertTrue(l.undoLast());
        assertEquals(66, l.value(1, 1));
    }

    @Test
    void leanAlarmForcesRicherOnly() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        st.smoothRadiusCells = 0;
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 50), 0, 200, st);
        l.checkLean(0, 90, 1.1, 1.0);
        l.checkLean(1, 90, 1.1, 1.0);
        assertTrue(l.isLeanAlarm());
        double t = 1;
        for (int i = 0; i < 400; i++) {
            l.learn(t += 0.05, 2, 2, 0.9, 1);   // wants leaner
        }
        assertEquals(50, l.value(2, 2), 1e-9);
    }

    @Test
    void afterAFuelCutLearningWaitsOneLambdaDelayNotForLambda() {
        AutotuneSettings st = new AutotuneSettings();
        Roles roles = Roles.auto("rpm", "map", "lambda", null, java.util.Arrays.asList("dfcoActive", "TPSValue", "coolant"));
        // the filter alone: the cut and its hold-off, then free even with lambda far from target
        ExclusionFilter f = new ExclusionFilter();
        double t = 10;
        assertNull(check(f, roles, st, t, 0, 1.0));
        assertEquals(ExclusionFilter.Reason.FUEL_CUT, check(f, roles, st, t += 0.1, 1, 1.9));
        assertEquals(ExclusionFilter.Reason.FUEL_CUT, check(f, roles, st, t += 0.1, 0, 1.4), "hold-off");
        assertNull(check(f, roles, st, t += 1, 0, 1.3), "no wait for lambda: a far-off table cannot block learning");

        // the session adds the lambda delay: dead time + 3 lags at this point, then learning again
        VeLearner learner = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 60), 0, 200, st);
        AutotuneSession session = new AutotuneSession(roles, st, learner, s -> 1.0);
        session.setRunning(true);
        double wait = session.delay().deadTime(2500, 50) + 3 * session.delay().lag();
        double t0 = 100;
        session.process(sample(roles, t0, 1, 1.9));
        assertEquals(ExclusionFilter.Reason.FUEL_CUT, session.lastReason());
        double cutEnd = t0 + 0.02;
        session.process(sample(roles, cutEnd, 0, 1.6));
        session.process(sample(roles, t0 + st.holdOff(ExclusionFilter.Reason.FUEL_CUT) + 0.05, 0, 1.3));
        boolean waiting = st.holdOff(ExclusionFilter.Reason.FUEL_CUT) + 0.05 < wait;
        if (waiting) {
            assertEquals(ExclusionFilter.Reason.FUEL_CUT, session.lastReason(), "air still reaching the sensor");
        }
        session.process(sample(roles, t0 + Math.max(wait, st.holdOff(ExclusionFilter.Reason.FUEL_CUT)) + 0.1, 0, 1.25));
        assertNull(session.lastReason(), "learning again although lambda is 25 % off target");
    }

    private static Sample sample(Roles roles, double t, double dfco, double lambda) {
        Map<String, Double> m = new HashMap<>();
        m.put("rpm", 2500.0);
        m.put("map", 50.0);
        m.put("lambda", lambda);
        m.put("dfcoActive", dfco);
        m.put("TPSValue", 20.0);
        m.put("coolant", 85.0);
        Sample s = new Sample(t, m, roles);
        s.setTarget(1.0);
        return s;
    }

    @Test
    void switchedOffConditionNeverStopsLearningAndIsSaved() {
        AutotuneSettings st = new AutotuneSettings();
        st.disabledConditions.add(ExclusionFilter.Reason.FUEL_CUT);
        Roles roles = Roles.auto("rpm", "map", "lambda", null, java.util.Arrays.asList("dfcoActive", "TPSValue", "coolant"));
        ExclusionFilter f = new ExclusionFilter();
        assertNull(check(f, roles, st, 10, 1, 1.0), "fuel cut switched off");
        assertFalse(f.activeConditions().contains(ExclusionFilter.Reason.FUEL_CUT), "and not shown as active");
        assertNull(check(f, roles, st, 10.1, 0, 1.4), "nor its hold-off");
        // still on: the filter list's Mixture row
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 10.2, 0, 2.5));
        assertEquals(java.util.Collections.singletonList("Mixture"), f.blockingFilters());

        AutotuneSettings copy = st.copy();
        assertEquals(st.disabledConditions, copy.disabledConditions);
        AutotuneSettings loaded = SettingsStore.fromJson(SettingsStore.toJson(st));
        assertEquals(st.disabledConditions, loaded.disabledConditions);
        assertTrue(loaded.isConditionEnabled(ExclusionFilter.Reason.OVERRUN));
    }

    private static ExclusionFilter.Reason check(ExclusionFilter f, Roles roles, AutotuneSettings st, double t, double dfco, double lambda) {
        Map<String, Double> m = new HashMap<>();
        m.put("rpm", 2500.0);
        m.put("map", 50.0);
        m.put("lambda", lambda);
        m.put("dfcoActive", dfco);
        m.put("TPSValue", 20.0);
        m.put("coolant", 85.0);
        Sample s = new Sample(t, m, roles);
        s.setTarget(1.0);
        return f.check(s, st, null);
    }

    @Test
    void filterListRowsBlockWithTheirOwnHold() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        Roles roles = Roles.auto("rpm", "map", "lambda", null, java.util.Arrays.asList("dfcoActive", "TPSValue", "coolant"));
        assertEquals("rpm >= 400 && rpm <= 9000", st.customFilters.get(0).expression);
        assertEquals("RPM", st.customFilters.get(0).name);
        assertEquals("lambda >= 0.6 && lambda <= 1.6", st.customFilters.get(1).expression);
        ExclusionFilter f = new ExclusionFilter();
        assertNull(check(f, roles, st, 10, 0, 1.0), "2500 rpm is inside 400..9000");
        st.customFilters.set(0, named("RPM", CustomFilter.parse("rpm >= 400 && rpm <= 2000", CustomFilter.Mode.REQUIRE, 1.0)));
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 11, 0, 1.0));
        assertEquals(java.util.Collections.singletonList("RPM"), f.blockingFilters());
        st.customFilters.set(0, named("RPM", CustomFilter.parse("rpm >= 400 && rpm <= 9000", CustomFilter.Mode.REQUIRE, 1.0)));
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 11.5, 0, 1.0), "the RPM row's hold");
        assertNull(check(f, roles, st, 12.1, 0, 1.0));

        // the mixture in AFR: "afr" is lambda × 14.7
        st.customFilters.set(1, named("Mixture", CustomFilter.parse("afr >= 11 && afr <= 16", CustomFilter.Mode.REQUIRE, 0)));
        assertNull(check(f, roles, st, 13, 0, 1.0));
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 13.1, 0, 1.2), "17.6 AFR");
        assertEquals(java.util.Collections.singletonList("Mixture"), f.blockingFilters());
        // the INI's own AFR channel is read as it is, and counts as a wideband formula during a fuel cut
        CustomFilter ini = CustomFilter.parse("AFRValue >= 11 && AFRValue <= 16", CustomFilter.Mode.REQUIRE, 0);
        Map<String, Double> m = new HashMap<>();
        m.put("AFRValue", 18.0);
        Sample afrSample = new Sample(0, m, roles);
        assertFalse(ini.allows(afrSample));
        assertTrue(ini.readsLambda(afrSample));

        // an INI row: blocks while it holds; its state is kept by name, the row itself comes from the INI
        CustomFilter cold = CustomFilter.ini("Minimum CLT", "coolant", "<", 90, true, 0.5);
        st.customFilters.add(cold);
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 20, 0, 1.0), "85 °C < 90");
        assertEquals(java.util.Collections.singletonList("Minimum CLT"), f.blockingFilters());
        st.customFilters.set(st.customFilters.size() - 1, cold.withValue(60));
        assertEquals(ExclusionFilter.Reason.FILTER, check(f, roles, st, 20.2, 0, 1.0), "hold");
        assertNull(check(f, roles, st, 21, 0, 1.0));
        AutotuneSettings back = SettingsStore.fromJson(SettingsStore.toJson(st));
        assertTrue(back.customFilters.stream().noneMatch(x -> x.source == CustomFilter.Source.INI));
        assertArrayEquals(new double[]{1, 60, 0.5}, back.iniFilterOverrides.get("Minimum CLT"), 1e-9);
        assertEquals("Mixture", back.customFilters.get(1).name);
        assertEquals("afr >= 11 && afr <= 16", back.customFilters.get(1).expression);

        assertTrue(CustomFilter.parse("engine & 16", CustomFilter.Mode.BLOCK, 0).expression.contains("&"));
    }

    private static CustomFilter named(String name, CustomFilter f) {
        f.name = name;
        return f;
    }

    @Test
    void thresholdTickBoxesSwitchSingleChecks() {
        AutotuneSettings st = new AutotuneSettings();
        st.customFilters.clear();
        Roles roles = Roles.auto("rpm", "map", "lambda", null, java.util.Arrays.asList("TPSValue"));
        // overrun: TPS 1 % or less at 1500 rpm or more; the check helper runs 2500 rpm at 20 % TPS
        st.overrunTpsMax = 25;
        assertEquals(ExclusionFilter.Reason.OVERRUN, check(new ExclusionFilter(), roles, st, 10, 0, 1.0));
        st.overrunRpmMin = 3000;
        assertNull(check(new ExclusionFilter(), roles, st, 10, 0, 1.0));
        st.overrunRpmEnabled = false;
        assertEquals(ExclusionFilter.Reason.OVERRUN, check(new ExclusionFilter(), roles, st, 10, 0, 1.0), "TPS alone");
        st.overrunTpsEnabled = false;
        assertNull(check(new ExclusionFilter(), roles, st, 10, 0, 1.0), "no check ticked: never overrun");
        AutotuneSettings back = SettingsStore.fromJson(SettingsStore.toJson(st));
        assertFalse(back.overrunTpsEnabled);
        assertFalse(back.overrunRpmEnabled);
        assertTrue(back.tpsRateEnabled);
    }

    @Test
    void oldSettingsBecomeFormulasAndLoseTheDefaultCltFilter() throws Exception {
        String json = "{\"crankingRpm\":500,\"rpmMax\":7000,\"lambdaMin\":0.7,\"lambdaMax\":1.4,"
            + "\"customFilters\":[{\"expression\":\"clt > 60\",\"mode\":\"REQUIRE\",\"hold\":0},"
            + "{\"expression\":\"tps < 80\",\"mode\":\"REQUIRE\",\"hold\":1}]}";
        AutotuneSettings s = SettingsStore.fromJson((JSONObject) new JSONParser().parse(json));
        List<String> exprs = new ArrayList<>();
        for (CustomFilter f : s.customFilters) {
            exprs.add(f.name + ": " + f.expression);
        }
        assertEquals(java.util.Arrays.asList("RPM: rpm >= 500 && rpm <= 7000", "Mixture: lambda >= 0.7 && lambda <= 1.4",
            "tps < 80: tps < 80"), exprs);
        AutotuneSettings again = SettingsStore.fromJson(SettingsStore.toJson(s));
        assertEquals(3, again.customFilters.size(), "migrated once");
    }

    @Test
    void filtersWindowListsTheConditionsAndThresholds() {
        SettingsTabs.FiltersTab tab = new SettingsTabs.FiltersTab(s -> {
        });
        List<String> texts = new ArrayList<>();
        collectTexts(tab, texts);
        for (String want : new String[]{"Cranking / after start", "Transient", "Overrun", "Wideband not ready",
            "TPS >", "MAP >", "RPM >", "TPS ≤", "RPM ≥", "below", "Add…"}) {
            assertTrue(texts.contains(want), want + " in " + texts);
        }
        for (String text : texts) {
            for (String gone : new String[]{"Shift", "Warm-up", "Launch", "RPM above range", "Mixture out of range",
                "Custom filter", "INI filter", "Valid mixture", "change max"}) {
                assertFalse(text.contains(gone), text);
            }
        }
        AutotuneSettings st = new AutotuneSettings();
        st.customFilters.add(2, CustomFilter.ini("Minimum CLT", "coolant", "<", 60, true, 0));
        st.customFilters.add(CustomFilter.parse("tps < 80", CustomFilter.Mode.REQUIRE, 0));
        tab.load(st, new Roles(), Collections.emptySet());
        javax.swing.JTable t = tab.tableForTests();
        assertEquals(6, t.getColumnCount(), "no source column");
        assertEquals(4, t.getRowCount());
        assertEquals("RPM", t.getValueAt(0, SettingsTabs.FiltersTab.COL_NAME));
        assertEquals("rpm >= 400 && rpm <= 9000", t.getValueAt(0, SettingsTabs.FiltersTab.COL_FORMULA));
        assertEquals(CustomFilter.Mode.REQUIRE, t.getValueAt(0, SettingsTabs.FiltersTab.COL_MODE));
        assertEquals("Learn only when", t.getValueAt(0, SettingsTabs.FiltersTab.COL_MODE).toString());
        assertEquals("Minimum CLT", t.getValueAt(2, SettingsTabs.FiltersTab.COL_NAME));

        // edits: the RPM formula, an INI value, a hold; the Mixture row follows the tune's unit
        t.setValueAt("rpm >= 600 && rpm <= 7000", 0, SettingsTabs.FiltersTab.COL_FORMULA);
        t.setValueAt("coolant < 70", 2, SettingsTabs.FiltersTab.COL_FORMULA);
        t.setValueAt(1.5, 3, SettingsTabs.FiltersTab.COL_HOLD);
        tab.setAfrDisplay(true);
        assertEquals("afr >= 8.8 && afr <= 23.5", t.getValueAt(1, SettingsTabs.FiltersTab.COL_FORMULA));
        tab.limitBoxesForTests().get("mapRateEnabled").doClick();
        AutotuneSettings out = new AutotuneSettings();
        tab.writeForTests(out);
        assertEquals("rpm >= 600 && rpm <= 7000", out.customFilters.get(0).expression);
        assertEquals("RPM", out.customFilters.get(0).name);
        assertEquals("afr >= 8.8 && afr <= 23.5", out.customFilters.get(1).expression);
        assertEquals(70, out.customFilters.get(2).value());
        assertEquals(1.5, out.customFilters.get(3).holdSeconds);
        assertArrayEquals(new double[]{1, 70, 0}, out.iniFilterOverrides.get("Minimum CLT"), 1e-9);
        assertFalse(out.mapRateEnabled);
        assertTrue(out.tpsRateEnabled);
    }

    private static void collectTexts(java.awt.Container c, List<String> out) {
        for (java.awt.Component k : c.getComponents()) {
            if (k instanceof javax.swing.JLabel) {
                out.add(((javax.swing.JLabel) k).getText());
            } else if (k instanceof javax.swing.AbstractButton) {
                out.add(((javax.swing.AbstractButton) k).getText());
            }
            if (k instanceof java.awt.Container) {
                collectTexts((java.awt.Container) k, out);
            }
        }
    }

    @Test
    void delayAndVeGridsUseTheAppsTableColours() {
        for (double t : new double[]{0, 0.25, 0.5, 0.75, 1}) {
            assertEquals(com.rusefi.ui.widgets.tune.CalibrationColorPalette.background(t, 0, 1), VeGridView.heat(t));
        }
    }

    @Test
    void autofillSaysWhyThereIsNothingToFill() {
        AutotuneSettings st = new AutotuneSettings();
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 60), 0, 200, st);
        Autofill.Result none = new Autofill(l, st).run(new Autofill.Options());
        assertEquals(0, none.anchors);
        assertTrue(none.values.isEmpty());
        assertTrue(AutofillDialog.explain(none).startsWith("Nothing to fill yet"), AutofillDialog.explain(none));
    }

    @Test
    void learningBoxShowsOnlyWhatStopsLearning() {
        LambdaChart.Lights lights = new LambdaChart.Lights();
        lights.update(null, Collections.emptySet(), Collections.emptyList(), false);
        assertEquals("Not running", lights.mainTextForTests());
        lights.update(null, Collections.emptySet(), Collections.emptyList(), true);
        assertEquals("● Learning", lights.mainTextForTests());
        lights.update(ExclusionFilter.Reason.FILTER,
            java.util.EnumSet.of(ExclusionFilter.Reason.TRANSIENT, ExclusionFilter.Reason.FILTER),
            java.util.Arrays.asList("Minimum CLT", "RPM"), true);
        assertEquals("■ Filter: Minimum CLT, RPM", lights.mainTextForTests());
        assertEquals("also: Transient", lights.alsoTextForTests());
        lights.update(ExclusionFilter.Reason.FUEL_CUT, Collections.emptySet(), Collections.emptyList(), true);
        assertEquals("■ Fuel cut · hold-off", lights.mainTextForTests());
        assertEquals("", lights.alsoTextForTests());
    }

    @Test
    void customFilterRequiresAndHolds() {
        AutotuneSettings st = new AutotuneSettings();
        st.customFilters.clear();
        st.customFilters.add(CustomFilter.parse("clt > 60", CustomFilter.Mode.REQUIRE, 2));
        Roles roles = Roles.auto("rpm", "map", "lambda", null, Collections.singletonList("coolant"));
        ExclusionFilter f = new ExclusionFilter();
        Map<String, Double> m = new HashMap<>();
        m.put("rpm", 2500.0);
        m.put("map", 50.0);
        m.put("lambda", 1.0);
        m.put("coolant", 50.0);
        Sample cold = new Sample(10, m, roles);
        cold.setTarget(1);
        assertEquals(ExclusionFilter.Reason.FILTER, f.check(cold, st, null));
        Map<String, Double> warm = new HashMap<>(m);
        warm.put("coolant", 70.0);
        Sample w1 = new Sample(11, warm, roles);
        w1.setTarget(1);
        assertEquals(ExclusionFilter.Reason.FILTER, f.check(w1, st, null), "hold time");
        Sample w2 = new Sample(13, warm, roles);
        w2.setTarget(1);
        assertNull(f.check(w2, st, null));
        assertThrows(IllegalArgumentException.class, () -> CustomFilter.parse("clt >", CustomFilter.Mode.BLOCK, 0));
    }

    @Test
    void delayTestMeasuresTheSimulatorsDelay() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        st.tuneMode = AutotuneSettings.TuneMode.LAMBDA_DELAY;
        st.testsPerCell = 2;
        Rig rig = new Rig(st, 70, 3);
        rig.sim.noise = 0.0005;
        // make the ECU table match the engine so lambda sits at target
        Map<int[], Double> exact = new HashMap<>();
        for (int r = 0; r < LOAD.length; r++) {
            for (int c = 0; c < RPM.length; c++) {
                exact.put(new int[]{r, c}, rig.sim.trueVe(RPM[c], LOAD[r]));
            }
        }
        rig.learner.setValues(0, "exact", exact);
        rig.sim.setRoute(new double[][]{{3000, 50, 40, 30}, {2200, 40, 40, 25}});
        rig.tester.setArmed(true);
        rig.drive(80);
        DelayTester.Built built = rig.tester.build(st);
        assertTrue(rig.tester.measuredCount() >= 2, "measured " + rig.tester.measuredCount() + ", rejected " + rig.tester.rejectedCount());
        double expected = 0.04 + 9000 / (3000 * 50.0);
        assertEquals(expected, built.deadTime[3][3], 0.015);
        assertEquals(0.06, built.lag, 0.03);
        // the step was always undone
        assertFalse(rig.tester.hasOverride());
    }

    @Test
    void delayTestNeverStepsWithoutTheDriversOk() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        st.tuneMode = AutotuneSettings.TuneMode.LAMBDA_DELAY;
        Rig rig = new Rig(st, 70, 3);
        rig.sim.noise = 0.0005;
        Map<int[], Double> exact = new HashMap<>();
        for (int r = 0; r < LOAD.length; r++) {
            for (int c = 0; c < RPM.length; c++) {
                exact.put(new int[]{r, c}, rig.sim.trueVe(RPM[c], LOAD[r]));
            }
        }
        rig.learner.setValues(0, "exact", exact);
        rig.sim.setRoute(new double[][]{{3000, 50, 40, 30}});
        double end = rig.sim.time() + 30;
        while (rig.sim.time() < end) {
            Map<String, Double> m = rig.sim.step(0.02, rig::ecuVe, 1.0);
            rig.session.process(new Sample(rig.sim.time(), m, rig.session.roles()));
            assertFalse(rig.tester.hasOverride(), "no step before the OK");
        }
        assertEquals(0, rig.tester.measuredCount());
        assertTrue(rig.tester.status().contains("OK"), rig.tester.status());
    }

    @Test
    void delayTableFollowsTheCurveAndCountsCellsBetweenTestPoints() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        DelayTester tester = new DelayTester(RPM, LOAD);
        java.util.function.BiFunction<Integer, Integer, Double> truth = (r, c) -> 0.05 + 8000 / (RPM[c] * LOAD[r]);
        int[][] points = {{1, 1}, {1, 5}, {5, 1}, {5, 5}, {3, 3}};
        for (int[] p : points) {
            tester.addResultForTests(p[0], p[1], truth.apply(p[0], p[1]) + (p[0] == 3 ? 0.02 : 0), 0.07);
        }
        DelayTester.Built built = tester.build(st);
        assertEquals(5, built.points);
        assertEquals(0.05, built.a, 0.02);
        // tested cells keep their own result
        assertEquals(truth.apply(3, 3) + 0.02, built.deadTime[3][3], 1e-9);
        // an untested cell next to the odd one leans its way; one far away follows the curve
        assertTrue(built.deadTime[3][4] > truth.apply(3, 4), "residual carries to the neighbour");
        assertEquals(truth.apply(7, 7), built.deadTime[7][7], 0.02);
        // between the four corners every cell counts; beyond the outline and its neighbours none does
        for (int r = 1; r <= 5; r++) {
            for (int c = 1; c <= 5; c++) {
                assertTrue(built.covered[r][c], r + "," + c);
            }
        }
        assertFalse(built.covered[7][7]);
        assertFalse(built.covered[0][7]);
        // the 1..5 square, the corners' neighbours out to 0 and 6, but not the middle of each outer edge
        // (a full cell outside the outline and next to no tested cell): 49 - 4 of 64 cells
        assertFalse(built.covered[0][3]);
        assertTrue(built.covered[0][0]);
        assertEquals(45 / 64.0, built.coverage, 1e-9);
        assertEquals(0.07, built.lag, 1e-9);
    }

    @Test
    void delayModelGivesPlausibleDelaysForEachLayout() {
        // a 2.5 L six with the stock downpipe sensor
        DelayModel stock = DelayModel.presets().get(0).model(2.5, 6, DelayModel.Sensor.CAN);
        assertEquals(DelayModel.Feed.BANK, stock.feed);
        double idle = stock.deadTime(800, 30);
        double cruise = stock.deadTime(3000, 50);
        double wot = stock.deadTime(3000, 100);
        assertTrue(idle > 0.3 && idle < 0.8, "idle " + idle);
        assertTrue(wot > 0.07 && wot < 0.2, "3000 rpm WOT " + wot);
        assertTrue(cruise > wot, "less load, longer delay at the same rpm");
        assertTrue(stock.deadTime(800, 30) - stock.deadTime(800, 100) > 0.1, "load matters a lot at idle");
        assertTrue(stock.deadTime(4500, 30) - stock.deadTime(4500, 100) < 0.05, "and little at high rpm");
        // a sensor further away, a turbine before it and one cylinder per sensor all add delay
        DelayModel far = DelayModel.presets().get(3).model(2.5, 6, DelayModel.Sensor.CAN);
        assertTrue(far.deadTime(2000, 50) > stock.deadTime(2000, 50));
        DelayModel turbo = DelayModel.presets().get(6).model(2.5, 6, DelayModel.Sensor.CAN);
        assertTrue(turbo.turbineVolume > 0);
        DelayModel twin = DelayModel.presets().get(4).model(1.8, 2, DelayModel.Sensor.CAN);
        assertTrue(twin.deadTime(900, 35) > 0.3, "big single cylinders at idle");
        // a slower wideband adds its own delay everywhere
        DelayModel slow = DelayModel.presets().get(0).model(2.5, 6, DelayModel.Sensor.FILTERED);
        assertEquals(DelayModel.Sensor.FILTERED.dead - DelayModel.Sensor.CAN.dead,
            slow.deadTime(3000, 80) - stock.deadTime(3000, 80), 1e-9);
        double[][] table = stock.table(RPM, LOAD);
        assertEquals(LOAD.length, table.length);
        assertEquals(stock.deadTime(RPM[2], LOAD[5]), table[5][2], 1e-12);
    }

    @Test
    void autofillKeepsTunedCellsAndEstimatesTheRest() {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.REFINE);
        double[][] trueVe = EngineSimulator.naShape(RPM, LOAD);
        VeLearner l = new VeLearner(RPM, LOAD, Grids.filled(LOAD.length, RPM.length, 60), 0, 200, st);
        Map<int[], Double> tuned = new HashMap<>();
        List<int[]> lock = new ArrayList<>();
        for (int r = 1; r <= 5; r++) {
            for (int c = 1; c <= 5; c++) {
                tuned.put(new int[]{r, c}, trueVe[r][c]);
                lock.add(new int[]{r, c});
            }
        }
        l.setValues(0, "tuned", tuned);
        l.setLocked(lock, true);
        Autofill.Options o = new Autofill.Options();
        o.peakTorqueRpm = 4500;
        o.richHighLoadPercent = 0;
        o.richOtherPercent = 0;
        Autofill.Result res = new Autofill(l, st).run(o);
        Autofill.accept(l, res, 1);
        assertEquals(trueVe[3][3], l.value(3, 3), 1e-9);
        assertTrue(Math.abs(l.value(3, 6) / trueVe[3][6] - 1) < 0.07, "next to the tuned area");
        assertTrue(Double.isFinite(res.insideError));
        assertEquals(VeLearner.Status.ESTIMATED, l.status(0, 7));
    }

    @Test
    void settingsSurviveJson() throws Exception {
        AutotuneSettings st = AutotuneSettings.of(AutotuneSettings.Preset.ROUGH_IN);
        st.customFilters.add(CustomFilter.parse("rpm > 1500 && tps < 80", CustomFilter.Mode.BLOCK, 1.5));
        st.holdOffSeconds.put(ExclusionFilter.Reason.OVERRUN, 2.5);
        String json = SettingsStore.toJson(st).toJSONString();
        AutotuneSettings back = SettingsStore.fromJson((JSONObject) new JSONParser().parse(json));
        assertEquals(AutotuneSettings.Correction.ABSOLUTE, back.correction);
        assertEquals(50, back.maxTotalPercent);
        assertEquals(3, back.customFilters.size(), "RPM, Mixture and the added formula");
        assertEquals(2.5, back.holdOff(ExclusionFilter.Reason.OVERRUN));
    }

    @Test
    void historyReturnsInterpolatedPoints() {
        LambdaDelay.History h = new LambdaDelay.History(10);
        h.add(0, 1000, 30);
        h.add(1, 2000, 50);
        double[] p = h.at(0.5);
        assertEquals(1500, p[0], 1e-9);
        assertEquals(40, p[1], 1e-9);
        assertNull(h.at(2));
    }
}
