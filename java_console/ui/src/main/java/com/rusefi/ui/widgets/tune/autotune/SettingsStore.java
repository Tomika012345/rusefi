package com.rusefi.ui.widgets.tune.autotune;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;

/**
 * Copies and serialises the plain public fields of {@link AutotuneSettings}: numbers, booleans and enums.
 * Unknown or invalid saved values are ignored, so older session files keep loading.
 */
final class SettingsStore {
    private SettingsStore() {
    }

    static void copyFields(AutotuneSettings from, AutotuneSettings to) {
        for (Field f : AutotuneSettings.class.getFields()) {
            if (Modifier.isFinal(f.getModifiers()) || Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            try {
                f.set(to, f.get(from));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @SuppressWarnings("unchecked")
    static JSONObject toJson(AutotuneSettings s) {
        JSONObject o = new JSONObject();
        for (Field f : AutotuneSettings.class.getFields()) {
            if (Modifier.isFinal(f.getModifiers()) || Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            try {
                Object v = f.get(s);
                o.put(f.getName(), v instanceof Enum ? ((Enum<?>) v).name() : v);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        JSONObject hold = new JSONObject();
        for (Map.Entry<ExclusionFilter.Reason, Double> e : s.holdOffSeconds.entrySet()) {
            hold.put(e.getKey().name(), e.getValue());
        }
        o.put("holdOffSeconds", hold);
        JSONArray disabled = new JSONArray();
        for (ExclusionFilter.Reason r : s.disabledConditions) {
            disabled.add(r.name());
        }
        o.put("disabledConditions", disabled);
        JSONArray custom = new JSONArray();
        AutotuneSettings synced = s.copy();
        synced.syncIniOverrides();
        JSONObject ini = new JSONObject();
        for (Map.Entry<String, double[]> e : synced.iniFilterOverrides.entrySet()) {
            JSONArray v = new JSONArray();
            for (double d : e.getValue()) {
                v.add(d);
            }
            ini.put(e.getKey(), v);
        }
        o.put("iniFilters", ini);
        for (CustomFilter c : s.customFilters) {
            if (c.source == CustomFilter.Source.INI) {
                // the INI rows come from the INI; only their state is kept, above
                continue;
            }
            JSONObject j = new JSONObject();
            j.put("expression", c.expression);
            j.put("mode", c.mode.name());
            j.put("hold", c.holdSeconds);
            j.put("enabled", c.enabled);
            j.put("name", c.name);
            custom.add(j);
        }
        o.put("customFilters", custom);
        return o;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static AutotuneSettings fromJson(JSONObject o) {
        AutotuneSettings s = new AutotuneSettings();
        for (Field f : AutotuneSettings.class.getFields()) {
            if (Modifier.isFinal(f.getModifiers()) || Modifier.isStatic(f.getModifiers()) || !o.containsKey(f.getName())) {
                continue;
            }
            Object v = o.get(f.getName());
            try {
                Class<?> t = f.getType();
                if (t == double.class && v instanceof Number) {
                    f.setDouble(s, ((Number) v).doubleValue());
                } else if (t == int.class && v instanceof Number) {
                    f.setInt(s, ((Number) v).intValue());
                } else if (t == boolean.class && v instanceof Boolean) {
                    f.setBoolean(s, (Boolean) v);
                } else if (t.isEnum() && v instanceof String) {
                    f.set(s, Enum.valueOf((Class<Enum>) t, (String) v));
                }
            } catch (IllegalArgumentException | IllegalAccessException ignored) {
                // keep the default for values an older or newer version wrote differently
            }
        }
        Object hold = o.get("holdOffSeconds");
        if (hold instanceof JSONObject) {
            for (Object k : ((JSONObject) hold).keySet()) {
                try {
                    Object v = ((JSONObject) hold).get(k);
                    if (v instanceof Number) {
                        s.holdOffSeconds.put(ExclusionFilter.Reason.valueOf((String) k), ((Number) v).doubleValue());
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        Object disabled = o.get("disabledConditions");
        if (disabled instanceof JSONArray) {
            for (Object k : (JSONArray) disabled) {
                try {
                    s.disabledConditions.add(ExclusionFilter.Reason.valueOf(String.valueOf(k)));
                } catch (IllegalArgumentException ignored) {
                    // a condition a newer or older version knew
                }
            }
        }
        Object ini = o.get("iniFilters");
        if (ini instanceof JSONObject) {
            for (Object k : ((JSONObject) ini).keySet()) {
                Object v = ((JSONObject) ini).get(k);
                if (v instanceof JSONArray && ((JSONArray) v).size() == 3) {
                    double[] d = new double[3];
                    for (int i = 0; i < 3; i++) {
                        d[i] = ((Number) ((JSONArray) v).get(i)).doubleValue();
                    }
                    s.iniFilterOverrides.put(String.valueOf(k), d);
                }
            }
        }
        Object custom = o.get("customFilters");
        if (custom instanceof JSONArray) {
            s.customFilters.clear();
            for (Object item : (JSONArray) custom) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject j = (JSONObject) item;
                try {
                    CustomFilter c = CustomFilter.parse((String) j.get("expression"),
                        CustomFilter.Mode.valueOf((String) j.get("mode")),
                        j.get("hold") instanceof Number ? ((Number) j.get("hold")).doubleValue() : 0);
                    c.enabled = !Boolean.FALSE.equals(j.get("enabled"));
                    if (j.get("name") instanceof String) {
                        c.name = (String) j.get("name");
                    }
                    s.customFilters.add(c);
                } catch (RuntimeException ignored) {
                }
            }
        }
        migrateFilterList(o, s);
        return s;
    }

    /**
     * Settings written before the filter list held formulas [tag:filter_list]: their RPM and mixture limits become
     * the RPM and Mixture rows, and the old default clt > 60 filter goes (the INI's Minimum CLT does that job).
     */
    private static void migrateFilterList(JSONObject o, AutotuneSettings s) {
        Object v = o.get("filterListVersion");
        if (v instanceof Number && ((Number) v).intValue() >= AutotuneSettings.FILTER_LIST_VERSION) {
            return;
        }
        if (o.get("customFilters") instanceof JSONArray) {
            s.customFilters.removeIf(f -> f.expression.replace(" ", "").equals("clt>60"));
            s.customFilters.add(0, AutotuneSettings.mixtureFilter(number(o, "lambdaMin", 0.6), number(o, "lambdaMax", 1.6)));
            s.customFilters.add(0, AutotuneSettings.rpmFilter(number(o, "crankingRpm", 400), number(o, "rpmMax", 9000)));
        }
        s.filterListVersion = AutotuneSettings.FILTER_LIST_VERSION;
    }

    private static double number(JSONObject o, String key, double fallback) {
        Object v = o.get(key);
        return v instanceof Number ? ((Number) v).doubleValue() : fallback;
    }
}
