package com.rusefi.ui.widgets.tune.autotune;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Saves the settings, mapping and delay table per firmware signature and table, so they carry over to the next
 * session (learning itself starts fresh), and writes backups with the learned values and statistics.
 */
public final class SessionStore {
    public static final class Saved {
        public AutotuneSettings settings;
        public double[] rpmAxis;
        public double[] loadAxis;
        public double[][][] state;
        public double[][] learned;
        public double[][] delayTable;
        public double delayLag = Double.NaN;
        public String delaySource;
        public long savedAt;
        public final java.util.Map<String, String> roles = new java.util.LinkedHashMap<>();
        public boolean lambdaAfr;
    }

    private final File folder;

    public SessionStore(File folder) {
        this.folder = folder;
    }

    public static SessionStore defaultStore() {
        return new SessionStore(new File(System.getProperty("user.home"), ".rusEFI" + File.separator + "autotune"));
    }

    public File folder() {
        return folder;
    }

    public File backups() {
        return new File(folder, "backups");
    }

    static String safe(String s) {
        return (s == null ? "none" : s).replaceAll("[^A-Za-z0-9._-]+", "_");
    }

    private File file(String signature, String table) {
        return new File(folder, safe(signature) + "__" + safe(table) + ".json");
    }

    @SuppressWarnings("unchecked")
    static JSONObject toJson(AutotuneSession s) {
        VeLearner l = s.learner();
        JSONObject o = new JSONObject();
        o.put("version", 1);
        o.put("savedAt", System.currentTimeMillis());
        o.put("settings", SettingsStore.toJson(s.settings()));
        o.put("rpmAxis", array(l.rpmAxis));
        o.put("loadAxis", array(l.loadAxis));
        o.put("learned", grid(l.values()));
        JSONArray state = new JSONArray();
        for (double[][] row : l.exportState()) {
            JSONArray r = new JSONArray();
            for (double[] cell : row) {
                r.add(array(cell));
            }
            state.add(r);
        }
        o.put("state", state);
        if (s.delay().usesTable()) {
            o.put("delayTable", grid(s.delay().table()));
            o.put("delayLag", s.delay().lag());
            o.put("delaySource", s.delay().source());
        }
        JSONObject roles = new JSONObject();
        for (java.util.Map.Entry<Roles.Role, String> e : s.roles().all().entrySet()) {
            roles.put(e.getKey().name(), e.getValue());
        }
        o.put("roles", roles);
        o.put("lambdaAfr", s.roles().isLambdaAfr());
        return o;
    }

    public void save(String signature, String table, AutotuneSession s) throws IOException {
        Files.createDirectories(folder.toPath());
        File f = file(signature, table);
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), toJson(s).toJSONString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    public File backup(String signature, String table, AutotuneSession s) throws IOException {
        Files.createDirectories(backups().toPath());
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        File f = new File(backups(), safe(signature) + "__" + safe(table) + "__" + stamp + ".json");
        Files.write(f.toPath(), toJson(s).toJSONString().getBytes(StandardCharsets.UTF_8));
        return f;
    }

    public Saved load(String signature, String table) {
        File f = file(signature, table);
        if (!f.isFile()) {
            return null;
        }
        try {
            return parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | ParseException | RuntimeException e) {
            return null;
        }
    }

    static Saved parse(String json) throws ParseException {
        JSONObject o = (JSONObject) new JSONParser().parse(json);
        Saved s = new Saved();
        s.settings = SettingsStore.fromJson((JSONObject) o.get("settings"));
        s.rpmAxis = doubles((JSONArray) o.get("rpmAxis"));
        s.loadAxis = doubles((JSONArray) o.get("loadAxis"));
        s.learned = grid((JSONArray) o.get("learned"));
        JSONArray state = (JSONArray) o.get("state");
        s.state = new double[state.size()][][];
        for (int r = 0; r < state.size(); r++) {
            JSONArray row = (JSONArray) state.get(r);
            s.state[r] = new double[row.size()][];
            for (int c = 0; c < row.size(); c++) {
                s.state[r][c] = doubles((JSONArray) row.get(c));
            }
        }
        if (o.get("delayTable") instanceof JSONArray) {
            s.delayTable = grid((JSONArray) o.get("delayTable"));
            s.delayLag = ((Number) o.get("delayLag")).doubleValue();
            s.delaySource = o.get("delaySource") instanceof String ? (String) o.get("delaySource") : null;
        }
        if (o.get("savedAt") instanceof Number) {
            s.savedAt = ((Number) o.get("savedAt")).longValue();
        }
        if (o.get("roles") instanceof JSONObject) {
            for (Object k : ((JSONObject) o.get("roles")).keySet()) {
                s.roles.put((String) k, (String) ((JSONObject) o.get("roles")).get(k));
            }
        }
        s.lambdaAfr = Boolean.TRUE.equals(o.get("lambdaAfr"));
        return s;
    }

    public void delete(String signature, String table) {
        File f = file(signature, table);
        if (f.isFile() && !f.delete()) {
            f.deleteOnExit();
        }
    }

    @SuppressWarnings("unchecked")
    private static JSONArray array(double[] v) {
        JSONArray a = new JSONArray();
        for (double d : v) {
            a.add(Double.isFinite(d) ? d : 0.0);
        }
        return a;
    }

    @SuppressWarnings("unchecked")
    private static JSONArray grid(double[][] g) {
        JSONArray a = new JSONArray();
        for (double[] row : g) {
            a.add(array(row));
        }
        return a;
    }

    private static double[] doubles(JSONArray a) {
        double[] v = new double[a.size()];
        for (int i = 0; i < v.length; i++) {
            v[i] = ((Number) a.get(i)).doubleValue();
        }
        return v;
    }

    private static double[][] grid(JSONArray a) {
        double[][] g = new double[a.size()][];
        for (int i = 0; i < g.length; i++) {
            g[i] = doubles((JSONArray) a.get(i));
        }
        return g;
    }
}
