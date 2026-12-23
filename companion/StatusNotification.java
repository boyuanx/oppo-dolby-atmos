package local.audio.atmos;

final class StatusNotification {
    static final class Content {
        final String title, text;

        Content(String title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    static Content format(int monitorState, boolean eqEnabled, boolean managingSystemAudio,
            int channels, boolean txActive, boolean surroundBoost, boolean volumeLeveler,
            boolean intelligentEq, String outputLabel, String presetName) {
        return format(monitorState, eqEnabled, managingSystemAudio, channels, txActive, surroundBoost,
                volumeLeveler, intelligentEq, outputLabel, presetName, false);
    }

    static Content format(int monitorState, boolean eqEnabled, boolean managingSystemAudio,
            int channels, boolean txActive, boolean surroundBoost, boolean volumeLeveler,
            boolean intelligentEq, String outputLabel, String presetName, boolean upmix) {
        String output = (outputLabel == null || outputLabel.isEmpty()) ? "Output" : outputLabel;
        String preset = (presetName == null || presetName.isEmpty()) ? "Flat" : presetName;
        if (monitorState == Monitor.DENIED) {
            return new Content("Studio", "KernelSU access required");
        }
        if (!eqEnabled) {
            return managingSystemAudio
                    ? new Content("EQ off  ·  " + output, "Managing system audio")
                    : new Content("Studio", "Equalizer off");
        }
        if (monitorState > 0 && (channels == ChannelMix.CHANNELS || upmix)) {
            String title = (channels == 2 ? "Upmixed to 5.1.2" : "7.1.4 Atmos") + "  ·  " + output;
            String dolby = surroundBoost && volumeLeveler ? "Surround · Leveler"
                    : surroundBoost ? "Surround"
                    : volumeLeveler ? "Leveler"
                    : null;
            if (intelligentEq) {
                return new Content(title,
                        dolby == null ? "Intelligent EQ" : "Intelligent EQ  ·  " + dolby);
            }
            return new Content(title,
                    preset + "  ·  " + (dolby == null ? (upmix ? "Standard" : "Dolby off") : dolby));
        }
        if (monitorState > 0) {
            if (intelligentEq) return new Content("Stereo  ·  " + output,
                    txActive ? "Intelligent EQ  ·  Dolby Mobile" : "Intelligent EQ");
            return new Content("Stereo  ·  " + output,
                    preset + "  ·  " + (txActive ? "Dolby Mobile" : "EQ only"));
        }
        return new Content("Ready  ·  " + output,
                monitorState == Monitor.CHECKING ? "Starting…" : "Waiting for playback");
    }
}
