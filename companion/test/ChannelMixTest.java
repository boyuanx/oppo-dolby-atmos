package local.audio.atmos;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public final class ChannelMixTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void invalid(Runnable edit) {
        try {
            edit.run();
            throw new AssertionError("Invalid edit accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    private static void flat(String text) {
        check(ChannelMix.decode(text).encode().equals(new ChannelMix().encode()));
    }

    private static RootEngine.RootCurve rootCurve(RootEngine.RootCurve previous, int[] levels,
                                                  int preamp, String record) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        for (int level : levels) out.writeShort(level);
        out.writeShort(preamp);
        out.writeUTF(record);
        return RootEngine.readCurve(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),
                levels.length, previous);
    }

    private static void rootCache() throws IOException {
        ChannelMix mix = new ChannelMix(31);
        int[] levels = new int[31];
        levels[17] = 600;
        levels[18] = 850;
        String record = mix.encode();
        RootEngine.RootCurve first = rootCurve(null, levels, 0, record);
        ChannelMix.Effective effective = first.effective();
        RootEngine.RootCurve same = rootCurve(first, levels.clone(), 0, record);
        check(same == first && same.effective() == effective);
        check(same.trim() == -ChannelMix.headroom(levels));

        RootEngine.RootCurve trimmed = rootCurve(first, levels, -1500, record);
        check(trimmed != first && trimmed.trim() == -1500 && trimmed.effective().trim(0) == -1500);
        mix.setMuted(0, true);
        mix.setAttenuation(0, -300);
        RootEngine.RootCurve remixed = rootCurve(first, levels, 0, mix.encode());
        check(remixed != first && remixed.effective().muted(0) && !effective.muted(0));
        check(remixed.effective().trim(0) == effective.trim(0) - 300);
        levels[17] = 0;
        check(rootCurve(first, levels, 0, record).trim() == -950);
        check(rootCurve(first, new int[5], 0, new ChannelMix(5).encode()).trim() == 0);

        try {
            rootCurve(first, levels, 0, record + ",");
            throw new AssertionError("Invalid cached mix record accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    public static void main(String[] args) throws IOException {
        String[] names = "FL FR FC LFE BL BR SL SR TFL TFR TBL TBR".split(" ");
        check(ChannelMix.MASK == 0x2d63f && ChannelMix.CHANNELS == names.length);
        for (int i = 0; i < names.length; i++) check(names[i].equals(ChannelMix.name(i)));

        ChannelMix mix = new ChannelMix();
        int[] global = new int[10];
        global[0] = 1500;
        global[9] = -1500;
        mix.setAttenuation(8, -250);
        mix.setOverlay(8, 0, 1500);
        mix.setOverlay(11, 9, -1500);
        mix.setAttenuation(11, -6000);
        ChannelMix.Effective result = mix.effective(global, -100);
        check(result.levels(8)[0] == 3000 && result.levels(11)[9] == -3000);
        check(result.trim(8) == -3100 && result.trim(0) == -2850 && result.trim(11) == -8850);
        for (int ch = 0; ch < ChannelMix.CHANNELS; ch++) {
            for (int level : result.levels(ch)) check(result.trim(ch) + level <= 0);
        }

        mix.setMuted(8, true);
        ChannelMix.Effective muted = mix.effective(global, -100);
        check(muted.muted(8) && !result.muted(8) && !muted.muted(0));
        check(muted.trim(0) == result.trim(0));
        check(muted.trim(8) == result.trim(8));
        check(new ChannelMix().effective(new int[10], -600).trim(0) == -600);

        String record = mix.encode();
        ChannelMix restored = ChannelMix.decode(record);
        check(restored.encode().equals(record));
        check(restored.muted(8) && restored.attenuation(11) == -6000);
        check(restored.overlay(8, 0) == 1500 && restored.overlay(11, 9) == -1500);
        flat(null);
        flat("");
        flat(record.replace("v1", "v2"));
        flat(record + ",");
        flat(record.substring(0, record.lastIndexOf(',')));
        flat(record.replace("-6000", "-6001"));
        flat(record.replace("-250,1,", "-250,2,"));
        flat(record.replace("-1500", "-1501"));
        flat(record.replace("-1500", "2147483648"));
        flat(record.replace("-1500", "x"));
        invalid(() -> mix.setAttenuation(0, 1));
        invalid(() -> mix.setOverlay(0, 0, 1501));
        invalid(() -> mix.effective(new int[9], 0));
        ChannelMix basic = new ChannelMix(5);
        basic.setOverlay(6, 2, 600);
        basic.setMuted(7, true);
        basic.setAttenuation(5, -200);
        check(ChannelMix.decode(basic.encode(), 5).encode().equals(basic.encode()));
        flat(basic.encode());
        for (String wrong : new String[]{record, basic.encode() + ",", basic.encode().replace("600", "1501")})
            check(ChannelMix.decode(wrong, 5).encode().equals(new ChannelMix(5).encode()));
        int[] boosts = {0, 1200, 600, 0, 0};
        ChannelMix.Effective five = basic.effective(boosts, 0);
        check(five.levels(6)[2] == 1200 && five.levels(5)[2] == 600);
        check(five.trim(6) < -1300 && five.trim(5) == five.trim(6) - 200);
        ChannelMix pro = new ChannelMix(31);
        pro.setMuted(1, true);
        pro.setAttenuation(11, -5800);
        pro.setOverlay(11, 30, -1200);
        int[] cuts = new int[31];
        cuts[30] = -900;
        ChannelMix.Effective applied = ChannelMix.decode(pro.encode(), 31).effective(cuts, -500);
        check(applied.levels(11)[30] == -1500 && applied.levels(0)[30] == -900);
        check(applied.trim(11) == -6000 && applied.muted(1));
        invalid(() -> pro.setOverlay(11, 30, 1501));
        pro.setOverlay(4, 17, 1200);
        cuts[17] = 600;
        applied = ChannelMix.decode(pro.encode(), 31).effective(cuts, 0);
        check(applied.levels(4)[17] == 1500 && applied.levels(0)[17] == 600);
        check(applied.sharedTrim() == -1600 && applied.trim(11) == -6000);
        cuts[18] = 1500;
        check(pro.effective(cuts, 0).sharedTrim() < -1600);
        cuts[0] = 1501;
        invalid(() -> pro.effective(cuts, 0));
        flat(pro.encode());
        check(ChannelMix.decode(record, 31).encode().equals(new ChannelMix(31).encode()));
        rootCache();
    }
}
