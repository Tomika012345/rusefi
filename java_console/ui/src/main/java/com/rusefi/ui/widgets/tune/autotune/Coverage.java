package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Tuning coverage numbers and up to three risk lines for the side panel. */
public final class Coverage {
    public enum Level {RED, AMBER, LOW}

    public static final class Risk {
        public final Level level;
        public final String text;

        Risk(Level level, String text) {
            this.level = level;
            this.text = text;
        }
    }

    public final Map<VeLearner.Status, Integer> counts;
    public final double tunedCellShare;
    public final double tunedTimeShare;
    public final List<Risk> risks = new ArrayList<>();

    public Coverage(AutotuneSession session) {
        VeLearner l = session.learner();
        AutotuneSettings st = session.settings();
        counts = l.statusCounts();
        int total = l.rows * l.cols;
        int tuned = counts.get(VeLearner.Status.TUNED) + counts.get(VeLearner.Status.LOCKED) + counts.get(VeLearner.Status.AUTO_LOCKED);
        tunedCellShare = total == 0 ? 0 : tuned / (double) total;
        tunedTimeShare = session.tunedTimeShare();

        int highLoad = 0, idle = 0, offIdle = 0, overrun = 0;
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                VeLearner.Status s = l.status(r, c);
                boolean untrusted = s == VeLearner.Status.NO_DATA || s == VeLearner.Status.ESTIMATED;
                if (!untrusted) {
                    continue;
                }
                double rpm = l.rpmAxis[c], load = l.loadAxis[r];
                if (load >= st.highLoadMin) {
                    highLoad++;
                } else if (rpm <= st.idleRpmMax && load <= st.idleLoadMax) {
                    idle++;
                } else if (rpm <= st.idleRpmMax * 1.8 && load <= st.idleLoadMax * 1.6) {
                    offIdle++;
                } else if (load <= 35 && rpm >= 2500) {
                    overrun++;
                }
            }
        }
        if (highLoad > 0) {
            risks.add(new Risk(Level.RED, String.format(Locale.ROOT, "%d high-load cells without data", highLoad)));
        }
        if (idle > 0) {
            risks.add(new Risk(Level.RED, String.format(Locale.ROOT, "%d idle cells without data", idle)));
        }
        if (offIdle > 0 && risks.size() < 3) {
            risks.add(new Risk(Level.AMBER, String.format(Locale.ROOT, "%d cells just off idle without data", offIdle)));
        }
        if (overrun > 0 && risks.size() < 3) {
            risks.add(new Risk(Level.LOW, String.format(Locale.ROOT, "%d overrun cells without data (low risk)", overrun)));
        }
    }
}
