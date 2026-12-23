package local.audio.atmos;

public final class StatusNotificationTest {
    private static void check(StatusNotification.Content actual, String title, String text) {
        if (!title.equals(actual.title) || !text.equals(actual.text)) {
            throw new AssertionError("Expected [" + title + " | " + text + "] but got ["
                    + actual.title + " | " + actual.text + "]");
        }
    }

    public static void main(String[] args) {
        // 1. 7.1.4 manual preset + both Dolby toggles
        check(StatusNotification.format(1, true, true, ChannelMix.CHANNELS, false,
                true, true, false, "Bluetooth", "Beo Grace"),
                "7.1.4 Atmos  ·  Bluetooth", "Beo Grace  ·  Surround · Leveler");

        // 2. 7.1.4 Intelligent EQ + Surround
        check(StatusNotification.format(1, true, true, ChannelMix.CHANNELS, false,
                true, false, true, "USB", "Beo Grace"),
                "7.1.4 Atmos  ·  USB", "Intelligent EQ  ·  Surround");

        // 2b. 7.1.4 Intelligent EQ alone (never "Dolby off")
        check(StatusNotification.format(1, true, true, ChannelMix.CHANNELS, false,
                false, false, true, "Bluetooth", "Beo Grace"),
                "7.1.4 Atmos  ·  Bluetooth", "Intelligent EQ");

        // 3. 7.1.4 Flat + Dolby off (null preset defaults to Flat)
        check(StatusNotification.format(1, true, false, ChannelMix.CHANNELS, false,
                false, false, false, "Bluetooth", null),
                "7.1.4 Atmos  ·  Bluetooth", "Flat  ·  Dolby off");

        // 4. 7.1.4 Leveler only
        check(StatusNotification.format(1, true, false, ChannelMix.CHANNELS, false,
                false, true, false, "Bluetooth", "Custom"),
                "7.1.4 Atmos  ·  Bluetooth", "Custom  ·  Leveler");

        // 5. Stereo + Dolby Mobile
        check(StatusNotification.format(1, true, true, 2, true,
                false, false, false, "Speaker", "Warm"),
                "Stereo  ·  Speaker", "Warm  ·  Dolby Mobile");

        // 6. Stereo + EQ only (null output defaults to Output)
        check(StatusNotification.format(1, true, false, 2, false,
                false, false, false, "", ""),
                "Stereo  ·  Output", "Flat  ·  EQ only");

        check(StatusNotification.format(1, true, false, 2, false,
                true, true, true, "USB", "Flat", true),
                "Upmixed to 5.1.2  ·  USB", "Intelligent EQ  ·  Surround · Leveler");
        check(StatusNotification.format(1, true, false, 2, false,
                false, false, false, "Bluetooth", "Warm", true),
                "Upmixed to 5.1.2  ·  Bluetooth", "Warm  ·  Standard");

        check(StatusNotification.format(1, true, false, 2, true,
                false, false, true, "Wired", "Warm", false),
                "Stereo  ·  Wired", "Intelligent EQ  ·  Dolby Mobile");

        // 7. Ready / idle
        check(StatusNotification.format(0, true, false, 0, false,
                false, false, false, "Bluetooth", "Flat"),
                "Ready  ·  Bluetooth", "Waiting for playback");

        // 8. Checking / starting
        check(StatusNotification.format(Monitor.CHECKING, true, true, 0, false,
                false, false, false, "Bluetooth", "Flat"),
                "Ready  ·  Bluetooth", "Starting…");

        // 9. EQ off + managing system audio vs. fully off
        check(StatusNotification.format(0, false, true, 0, false,
                false, false, false, "Bluetooth", "Flat"),
                "EQ off  ·  Bluetooth", "Managing system audio");
        check(StatusNotification.format(0, false, false, 0, false,
                false, false, false, "Bluetooth", "Flat"),
                "Studio", "Equalizer off");

        // 10. KernelSU denied takes precedence
        check(StatusNotification.format(Monitor.DENIED, true, true, ChannelMix.CHANNELS, true,
                true, true, true, "Bluetooth", "Beo Grace"),
                "Studio", "KernelSU access required");

        System.out.println("Status notification tests passed");
    }
}
