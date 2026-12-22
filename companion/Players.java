package local.audio.atmos;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Players {
    static final int UNAVAILABLE = -1, MULTIPLE = -2;
    private static final Pattern TRACK = Pattern.compile(
            "type:android\\.media\\.AudioTrack +u/pid:(\\d+)/(\\d+) +state:(started|paused) +"
            + "attr:AudioAttributes: +usage=USAGE_MEDIA +.* +sessionId:(\\d+)\\b");
    private static final Pattern TRACK_KEY = Pattern.compile(
            "AudioPlaybackConfiguration piid:[0-9]+ deviceIds:\\[[0-9]*\\] .*FormatInfo\\{.*\\}");
    private static final Pattern ACTIVE_ROW = Pattern.compile(
            "(?:[A-Z]+\\s+)?[0-9]+\\s+yes\\s+[0-9]+/\\s*(-?[0-9]+)\\s+(-?[0-9]+)\\s+.*");
    private static final Pattern HEADPHONE_OUTPUT = Pattern.compile(
            "Output devices: 0x[0-9a-fA-F]+ [(]AUDIO_DEVICE_OUT_(BLUETOOTH_A2DP(_HEADPHONES|_SPEAKER)?"
            + "|BLE_(HEADSET|SPEAKER)|USB_(HEADSET|DEVICE)|WIRED_(HEADSET|HEADPHONES))[)]");

    static final class Result {
        // Only an unambiguous live or paused AudioTrack can supply a reuse key.
        final String track, reclaimTrack;
        final int session, pid;
        final boolean stereo, atmos, routedStereo, unspatializedAtmos;
        int nativeChannels() {
            return atmos ? ChannelMix.CHANNELS : stereo ? 2 : 0;
        }

        Result(int id, boolean stereo) {
            this(id, stereo, false, 0, false, null, false);
        }
        Result(int id, boolean stereo, boolean atmos, int pid, boolean routedStereo, String track) {
            this(id, stereo, atmos, pid, routedStereo, track, false);
        }
        Result(int id, boolean stereo, boolean atmos, int pid, boolean routedStereo, String track,
                boolean unspatializedAtmos) {
            // Reclaim additionally verifies the selected output port and live mixer.
            // Pause/resume still requires a device ID directly from the player.
            this.reclaimTrack = track;
            this.track = track != null && track.contains("deviceIds:[]") ? null : track;
            this.pid = id > 0 ? pid : 0;
            this.session = id;
            this.atmos = id > 0 && atmos && !stereo;
            this.stereo = id > 0 && stereo;
            this.routedStereo = this.stereo && routedStereo;
            this.unspatializedAtmos = id > 0 && unspatializedAtmos && !stereo && !atmos;
        }
    }

    // Only current clients for the process owning the playing track. Ignore historical events.
    static String codec(BufferedReader reader, int pid) throws IOException {
        boolean match = false;
        String owner = "Pid: " + pid;
        String name = "", codec = "";
        for (String line; (line = reader.readLine()) != null;) {
            line = line.trim();
            if (line.startsWith("Process Pid override:") || line.startsWith("Events logs")) break;
            if (line.startsWith("Pid:")) match = pid > 0 && line.equals(owner);
            if (!match) continue;
            if (line.equals("Client:")) name = "";
            if (line.startsWith("Name: ")) name = line.substring(6);
            if (!line.contains("-audio-codec:")) continue;
            String format;
            switch (name) {
                case "c2.dolby.eac3.decoder.eac3-joc": format = "E-AC-3 JOC"; break;
                case "c2.android.aac.decoder": format = "AAC"; break;
                case "c2.android.flac.decoder": format = "FLAC"; break;
                case "c2.android.mp3.decoder": format = "MP3"; break;
                case "c2.android.opus.decoder": format = "Opus"; break;
                default: return "";
            }
            if (!codec.isEmpty() && !codec.equals(format)) return "";
            codec = format;
        }
        return codec;
    }

    static boolean endsOutput(String line) {
        if (line.startsWith("Input thread ") || line.startsWith("Record thread ")
                || line.startsWith("Mmap thread ") || line.startsWith("MMAP thread ")
                || line.startsWith("- Output thread ") || line.startsWith("- Input thread ")) return true;
        int start = 0;
        while (start < line.length() && line.charAt(start) <= ' ') start++;
        return line.startsWith("Local log:", start);
    }

    private static boolean groupEquals(String line, Matcher match, int group, String value) {
        int start = match.start(group);
        return match.end(group) - start == value.length() && line.startsWith(value, start);
    }

    private static boolean activeRow(Matcher row, String line, String uid, String session) {
        return row.reset(line).matches()
                && groupEquals(line, row, 1, uid) && groupEquals(line, row, 2, session);
    }

    // Require the actual insert on one active headphone output, never a connected-device list.
    static boolean bluetooth(BufferedReader lines, int effectId, boolean spatial, int uid, int session) throws IOException {
        return bluetooth(lines, effectId, spatial, uid, session, null);
    }

    static boolean bluetooth(BufferedReader lines, int effectId, boolean spatial, int uid, int session,
                             StereoBypass.Probe probe) throws IOException {
        return bluetooth(lines, effectId, spatial, uid, session, probe, null);
    }

    static boolean bluetooth(BufferedReader lines, int effectId, boolean spatial, int uid, int session,
                             StereoBypass.Probe probe, Reclaim reclaim) throws IOException {
        Matcher row = ACTIVE_ROW.matcher("");
        Matcher devices = HEADPHONE_OUTPUT.matcher("");
        String uidText = Integer.toString(uid), sessionText = Integer.toString(session);
        boolean output = false, single = false, a2dp = false, owner = false;
        String effect = "Effect ID " + effectId + ":";
        for (String line; (line = lines.readLine()) != null;) {
            if (probe != null) probe.accept(line);
            if (line.startsWith("Output thread ")) {
                output = line.endsWith(spatial ? "(SPATIALIZER):" : "(MIXER):");
                single = a2dp = owner = false;
            }
            if (!output) continue;
            if (endsOutput(line)) {
                output = false;
                continue;
            }
            line = line.trim();
            if (line.startsWith("activeTracks:")) single = line.startsWith("activeTracks:1 ")
                    && (reclaim == null || line.endsWith("standby:no"));
            else if (line.startsWith("Output devices:"))
                a2dp = devices.reset(line).matches();
            else if (line.equals(effect)) {
                if (reclaim != null && !reclaim.check(lines, session)) return false;
                while (probe != null && probe.result < 0 && (line = lines.readLine()) != null) {
                    if (line.startsWith("Output thread ") || endsOutput(line)) break;
                    probe.accept(line);
                }
                return single && a2dp && owner;
            } else if (!owner && line.contains("yes") && activeRow(row, line, uidText, sessionText)) owner = true;
        }
        return false;
    }

    static final class Reclaim {
        private final int pid;
        boolean policyEnabled;

        Reclaim(int pid) { this.pid = pid; }

        boolean check(BufferedReader lines, int session) throws IOException {
            String header = lines.readLine(), state = lines.readLine();
            if (header == null || state == null || !header.trim().replaceAll("\\s+", " ")
                    .equals("Session State Registered Internal Enabled Suspended:")) return false;
            String row = state.trim().replaceAll("\\s+", " ");
            // AudioFlinger pads short session numbers to five decimal places.
            row = row.replaceFirst("^0+(?=[1-9])", "");
            policyEnabled = row.equals(session + " 003 y n y n");
            return (policyEnabled || row.equals(session + " 003 y n n n")) && soleClient(lines, pid);
        }
    }

    // Only the client table belonging to the matched insert can authorize reuse.
    static boolean soleClient(BufferedReader lines, int pid) throws IOException {
        for (String line; (line = lines.readLine()) != null;) {
            line = line.trim();
            if (line.startsWith("Effect ID ") || line.startsWith("Output thread ")
                    || line.startsWith("Status Engine:") || endsOutput(line)) return false;
            if (!line.endsWith(" Clients:")) continue;
            if (!line.equals("1 Clients:")) return false;
            String header = lines.readLine(), client = lines.readLine();
            return header != null && header.trim().matches("Pid\\s+Priority\\s+Ctrl\\s+Locked\\s+client\\s+server")
                    && client != null && client.trim().matches(pid + "\\s+0\\s+yes\\s+.*");
        }
        return false;
    }

    // Muted static tracks can keep advancing while the mixer never starts new inserts.
    // Defer a retry only for a matching active row in the current output track table.
    static boolean inStandby(BufferedReader lines, int uid, int session) throws IOException {
        Matcher row = ACTIVE_ROW.matcher("");
        String uidText = Integer.toString(uid), sessionText = Integer.toString(session);
        boolean output = false, standby = false, tracks = false;
        for (String line; (line = lines.readLine()) != null;) {
            if (line.startsWith("Output thread ")) {
                output = true;
                standby = tracks = false;
            }
            if (!output) continue;
            line = line.trim();
            if (line.startsWith("Local log:")) output = false;
            else if (line.startsWith("activeTracks:")) standby = line.endsWith("standby:yes");
            else if (line.startsWith("Type") && line.contains("Client(pid/uid)")) tracks = true;
            else if (tracks && line.contains("yes") && activeRow(row, line, uidText, sessionText)) return standby;
        }
        return false;
    }

    static int read(BufferedReader reader, int uid) throws IOException {
        return inspect(reader, uid).session;
    }

    static Result inspect(BufferedReader reader, int uid) throws IOException {
        boolean stereo = true, atmos = true, routedStereo = true, unspatializedAtmos = true;
        boolean players = false;
        int found = 0, pid = 0, candidates = 0, candidateSession = 0;
        String track = null;
        String uidText = Integer.toString(uid);
        Matcher m = TRACK.matcher("");
        Matcher key = TRACK_KEY.matcher("");
        Set<Integer> other = new HashSet<>();
        for (String line; (line = reader.readLine()) != null;) {
            line = line.trim();
            if (!players) {
                players = line.equals("players:");
                continue;
            }
            if (line.startsWith("(not logged)")) line = line.substring(12).trim();
            if (line.isEmpty() || line.startsWith("ducked players piids:"))
                return new Result(other.contains(found) ? MULTIPLE : found, stereo, atmos, pid, routedStereo,
                        candidates == 1 && !other.contains(candidateSession) ? track : null, unspatializedAtmos);
            if (!line.startsWith("AudioPlaybackConfiguration piid:")) return new Result(UNAVAILABLE, false);
            if (!m.reset(line).find()) continue;
            boolean paused = line.charAt(m.start(3)) == 'p';
            int id, process;
            try {
                process = Integer.parseInt(line, m.start(2), m.end(2), 10);
                id = Integer.parseInt(line, m.start(4), m.end(4), 10);
            } catch (NumberFormatException e) {
                return new Result(UNAVAILABLE, false);
            }
            if (id == 0) continue;
            if (!groupEquals(line, m, 1, uidText)) {
                if (!paused) other.add(id);
                continue;
            }
            candidates++;
            candidateSession = id;
            // Include piid, output devices, UID/PID, session ID and the full format.
            // Unknown or changed metadata simply forces a fresh insert.
            if (candidates == 1 && key.reset(line).matches())
                track = line.substring(0, m.start(3)) + line.substring(m.end(3));
            if (paused) continue;
            if (found != 0 && found != id) return new Result(MULTIPLE, false);
            // ColorOS can route stereo through the shared spatializer thread.
            // The player mask selects the preset. The insert can be wider.
            // A2DP/USB/wired can spatialize non-48 kHz players on a 48 kHz mixer.
            // DedicatedEffect verifies the actual insert rate and mask before enabling.
            boolean routed = line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=48000}")
                    || line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=44100}")
                    || line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=88200}")
                    || line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=96000}")
                    || line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=176400}")
                    || line.contains("FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=192000}");
            routedStereo &= routed;
            stereo &= routed || line.contains("FormatInfo{isSpatialized=false, channelMask=0x3,");
            atmos &= line.contains("FormatInfo{isSpatialized=true, channelMask=0x2d63f, sampleRate=48000}");
            unspatializedAtmos &= line.contains("FormatInfo{isSpatialized=false, channelMask=0x2d63f, sampleRate=48000}");
            pid = found == 0 || pid == process ? process : 0;
            found = id;
        }
        return new Result(UNAVAILABLE, false);
    }
}
