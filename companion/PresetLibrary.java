package local.audio.atmos;

import android.content.SharedPreferences;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Named snapshots. Import validates an entire document before touching the local library. */
final class PresetLibrary {
    static final int LIMIT = 64, NAME_LENGTH = 40;
    private static final int MAX_BYTES = 256 * 1024;
    private static final String FORMAT = "atmosEqPresetsV1";
    private static final String REVISION = "presetRevision";
    // Preferences return the same string until it changes, so a hit is usually an identity check.
    private static volatile Parsed parsed;
    private long revision;
    final Map<String, CurveSettings> entries = new LinkedHashMap<>();

    /** The last document read. Callers get their own map and never edit the curves in it. */
    private static final class Parsed {
        final String data;
        final Map<String, CurveSettings> entries;

        Parsed(String data, Map<String, CurveSettings> entries) {
            this.data = data;
            this.entries = entries;
        }
    }

    // The original preference file remains the stereo bank. Seed before either bank is edited.
    static void seedSpatial(SharedPreferences stereo, SharedPreferences spatial) {
        if (spatial.getBoolean("initialized", false)) return;
        SharedPreferences.Editor out = spatial.edit();
        stereo.getAll().forEach((key, value) -> {
            if (key.equals("enabled") || key.startsWith("tx") || key.startsWith("spatial")
                    || key.equals("includeLfe")) return;
            if (key.equals(FORMAT)) {
                try {
                    PresetLibrary copy = new PresetLibrary();
                    copy.merge(load(stereo), true);
                    out.putString(key, copy.encode());
                } catch (IllegalStateException | IllegalArgumentException invalid) {
                    // Keep malformed source data available for recovery without blocking playback.
                    out.putString(key, (String) value);
                }
            } else if (value instanceof String) out.putString(key, (String) value);
            else if (value instanceof Integer) out.putInt(key, (Integer) value);
            else if (value instanceof Boolean) out.putBoolean(key, (Boolean) value);
            else if (value instanceof Long) out.putLong(key, (Long) value);
        });
        out.putBoolean("initialized", true).apply();
    }

    static void checkName(String name) {
        if (name.isEmpty() || name.length() > NAME_LENGTH || !name.equals(name.trim())
                || name.codePoints().anyMatch(c -> Character.isISOControl(c)
                    || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE))
            throw new IllegalArgumentException("Invalid name");
    }

    static PresetLibrary load(SharedPreferences prefs) {
        String data = prefs.getString(FORMAT, null);
        try {
            PresetLibrary library = new PresetLibrary();
            if (data != null) {
                Parsed latest = parsed;
                if (latest == null || !latest.data.equals(data))
                    parsed = latest = new Parsed(data, parse(new StringReader(data)).entries);
                library.entries.putAll(latest.entries);
            }
            library.revision = prefs.getLong(REVISION, 0L);
            return library;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    void save(SharedPreferences prefs) {
        edit(prefs).putString(FORMAT, encode()).apply();
    }

    // These actions run on the main thread. A second panel can change the
    // library or its selection while the first is showing a confirmation.
    private boolean fresh(SharedPreferences prefs) {
        return revision == prefs.getLong(REVISION, 0L);
    }

    private SharedPreferences.Editor edit(SharedPreferences prefs) {
        return prefs.edit().putLong(REVISION, ++revision);
    }

    private static String key(int bands) { return "currentPreset." + bands; }

    static void clearSelection(SharedPreferences prefs, int bands) {
        prefs.edit().remove(key(bands)).apply();
    }

    String selected(SharedPreferences prefs, int bands) {
        String name = prefs.getString(key(bands), null);
        CurveSettings curve = entries.get(name);
        return curve != null && curve.hz.length == bands ? name : null;
    }

    boolean select(SharedPreferences prefs, String name) {
        return select(prefs, name, false);
    }

    boolean select(SharedPreferences prefs, String name, boolean bluetooth) {
        CurveSettings curve = entries.get(name);
        if (curve == null || !fresh(prefs)) return false;
        curve.restore(prefs, bluetooth);
        edit(prefs).putString(key(curve.hz.length), name).apply();
        return true;
    }

    boolean store(SharedPreferences prefs, String name, CurveSettings curve, boolean update) {
        checkName(name);
        int count = curve.hz.length;
        if (!fresh(prefs) || curve.channel >= 0) return false;
        if (update) {
            if (!name.equals(selected(prefs, count))) return false;
        } else if (entries.containsKey(name) || entries.size() >= LIMIT) return false;
        entries.put(name, curve);
        edit(prefs).putString(FORMAT, encode()).putString(key(count), name).apply();
        return true;
    }

    boolean delete(SharedPreferences prefs, String name) {
        if (!fresh(prefs)) return false;
        CurveSettings curve = entries.remove(name);
        if (curve == null) return false;
        String key = key(curve.hz.length);
        SharedPreferences.Editor out = edit(prefs).putString(FORMAT, encode());
        if (name.equals(prefs.getString(key, null))) out.remove(key);
        out.apply();
        return true;
    }

    // Never overwrite a local name, even if the incoming file changes its mode.
    int merge(PresetLibrary incoming, boolean spatial) {
        Map<String, CurveSettings> combined = new LinkedHashMap<>(entries);
        incoming.entries.forEach((name, curve) -> {
            if (!combined.containsKey(name)) {
                // Import the EQ only when crossing between stereo and spatial libraries.
                if (spatial && curve.surround >= 0)
                    combined.put(name, new CurveSettings(curve.levels.clone(), curve.preamp, curve.mix.encode()));
                else if (!spatial && curve.dolbySurround >= 0)
                    combined.put(name, new CurveSettings(curve.levels.clone(), curve.preamp, curve.mix.encode()));
                else combined.put(name, curve);
            }
        });
        if (combined.size() > LIMIT) throw new IllegalArgumentException("Too many presets");
        int count = combined.size() - entries.size();
        entries.putAll(combined);
        return count;
    }

    String encode() {
        StringWriter buf = new StringWriter();
        try (JsonWriter out = new JsonWriter(buf)) {
            out.beginObject().name(FORMAT).beginArray();
            for (Map.Entry<String, CurveSettings> item : entries.entrySet()) {
                CurveSettings curve = item.getValue();
                out.beginObject().name("name").value(item.getKey())
                        .name("preampMb").value(curve.preamp).name("gainsMb").beginArray();
                for (int gain : curve.levels) out.value(gain);
                out.endArray().name("mix").value(curve.mix.encode());
                if (curve.surround >= 0)
                    out.name("surround").value(curve.surround).name("bass").value(curve.bass);
                if (curve.dolbySurround >= 0 && curve.dolbyLeveler >= 0)
                    out.name("dolbySurround").value(curve.dolbySurround == 1)
                            .name("dolbyLeveler").value(curve.dolbyLeveler == 1);
                out.endObject();
            }
            out.endArray().endObject();
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return buf.toString();
    }

    static PresetLibrary read(InputStream stream) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int n; (n = stream.read(chunk)) != -1; ) {
            if (buf.size() + n > MAX_BYTES) throw new IOException("File too large");
            buf.write(chunk, 0, n);
        }
        return parse(new InputStreamReader(new ByteArrayInputStream(buf.toByteArray()),
                StandardCharsets.UTF_8.newDecoder()));
    }

    private static PresetLibrary parse(Reader text) throws IOException {
        PresetLibrary library = new PresetLibrary();
        try (JsonReader in = new JsonReader(text)) {
            in.beginObject();
            if (!FORMAT.equals(in.nextName())) throw new IOException("Unknown format");
            in.beginArray();
            while (in.hasNext()) {
                if (library.entries.size() >= LIMIT) throw new IOException("Too many presets");
                String name = null, mix = null;
                Integer preamp = null, surround = null, bass = null;
                Boolean dolbySurround = null, dolbyLeveler = null;
                int[] gains = null;
                in.beginObject();
                while (in.hasNext()) {
                    String key = in.nextName();
                    if (key.equals("name") && name == null && in.peek() == JsonToken.STRING) {
                        name = in.nextString();
                        checkName(name);
                    } else if (key.equals("surround") && surround == null) {
                        surround = number(in);
                    } else if (key.equals("bass") && bass == null) {
                        bass = number(in);
                    } else if (key.equals("dolbySurround") && dolbySurround == null
                            && in.peek() == JsonToken.BOOLEAN) {
                        dolbySurround = in.nextBoolean();
                    } else if (key.equals("dolbyLeveler") && dolbyLeveler == null
                            && in.peek() == JsonToken.BOOLEAN) {
                        dolbyLeveler = in.nextBoolean();
                    } else if (key.equals("preampMb") && preamp == null) {
                        preamp = number(in);
                    } else if (key.equals("gainsMb") && gains == null) {
                        int[] values = new int[31];
                        int n = 0;
                        in.beginArray();
                        while (in.hasNext()) {
                            if (n == values.length) throw new IOException("Too many bands");
                            values[n++] = number(in);
                        }
                        in.endArray();
                        gains = Arrays.copyOf(values, n);
                    } else if (key.equals("mix") && mix == null && in.peek() == JsonToken.STRING) {
                        mix = in.nextString();
                        if (mix.length() > 3000) throw new IOException("Invalid mix");
                    } else throw new IOException("Unknown or duplicate field");
                }
                in.endObject();
                if (name == null || preamp == null || mix == null || gains == null
                        || library.entries.containsKey(name)) throw new IOException("Invalid preset");
                CurveSettings curve = new CurveSettings(gains, preamp, mix);
                if (surround != null || bass != null) {
                    if (surround == null || bass == null || !DedicatedEffect.validTx(surround, bass))
                        throw new IOException("Invalid Dolby Mobile settings");
                    curve.surround = surround;
                    curve.bass = bass;
                }
                if (dolbySurround != null || dolbyLeveler != null) {
                    if (dolbySurround == null || dolbyLeveler == null || surround != null || bass != null)
                        throw new IOException("Invalid Dolby settings");
                    curve.dolbySurround = dolbySurround ? 1 : 0;
                    curve.dolbyLeveler = dolbyLeveler ? 1 : 0;
                }
                library.entries.put(name, curve);
            }
            in.endArray();
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing content");
        }
        return library;
    }

    private static int number(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.NUMBER) throw new IOException("Expected integer");
        return Integer.parseInt(in.nextString());
    }
}
