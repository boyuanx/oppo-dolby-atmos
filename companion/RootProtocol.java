package local.audio.atmos;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** The root pipe's wire format. A change here requires a new RootEngine.VERSION. */
final class RootProtocol {
    private static int profile(int value) throws IOException {
        if (value != SpatialProfile.UNSET && !SpatialProfile.valid(value)) throw new IOException("Invalid profile");
        return value;
    }

    /** Session EQ request. The leading mode byte is the stereo band count. */
    static final class Sync {
        final int uid, direct, width, wirelessWidth, bass, profile, stereoProfile;
        final boolean lfe, manageSystem;
        final InsertIdentity previous;
        final RootEngine.RootCurve stereo, atmos;

        Sync(DataInputStream in, int mode, RootEngine.RootCurve lastStereo, RootEngine.RootCurve lastAtmos)
                throws IOException {
            uid = in.readInt();
            direct = in.readInt();
            previous = InsertIdentity.read(in);
            width = in.readByte();
            wirelessWidth = in.readByte();
            bass = in.readByte();
            profile = profile(in.readByte());
            lfe = in.readBoolean();
            manageSystem = in.readBoolean();
            stereoProfile = in.readByte();
            if (stereoProfile != SpatialProfile.UNSET && !SpatialProfile.validStereo(stereoProfile))
                throw new IOException("Invalid stereo profile");
            if (uid < 10000 || direct < 0) throw new IOException("Invalid player");
            if (!DedicatedEffect.validTx(width, bass) || !DedicatedEffect.validTx(wirelessWidth, bass))
                throw new IOException("Invalid Dolby Mobile settings");
            stereo = RootEngine.readCurve(in, mode, lastStereo);
            atmos = RootEngine.readCurve(in, in.readUnsignedByte(), lastAtmos);
        }

        static void write(DataOutputStream out, int uid, int direct, InsertIdentity previous, int width,
                          int wirelessWidth, int bass, int profile, boolean lfe, boolean manageSystem,
                          int stereoProfile, CurveSettings stereo, CurveSettings atmos) throws IOException {
            out.writeByte(stereo.hz.length);
            out.writeInt(uid);
            out.writeInt(direct);
            InsertIdentity.write(out, previous);
            out.writeByte(width);
            out.writeByte(wirelessWidth);
            out.writeByte(bass);
            out.writeByte(profile);
            out.writeBoolean(lfe);
            out.writeBoolean(manageSystem);
            out.writeByte(stereoProfile);
            writeCurve(out, stereo);
            out.writeByte(atmos.hz.length);
            writeCurve(out, atmos);
        }

        private static void writeCurve(DataOutputStream out, CurveSettings curve) throws IOException {
            for (int level : curve.levels) out.writeShort(level);
            out.writeShort(curve.preamp);
            out.writeUTF(curve.mix.encode());
        }
    }

    static void writeReply(DataOutputStream out, RootBridge.Reply reply) throws IOException {
        out.writeInt(reply.status);
        out.writeInt(reply.channels);
        out.writeInt(reply.blocks);
        InsertIdentity.write(out, reply.insert);
        out.writeBoolean(reply.txActive);
        out.writeBoolean(reply.txAdjustable);
        out.writeBoolean(reply.bluetooth);
        out.writeUTF(reply.codec);
        out.writeByte(reply.profile);
    }

    static RootBridge.Reply readReply(DataInputStream in) throws IOException {
        // Arguments are evaluated in wire order.
        return new RootBridge.Reply(in.readInt(), in.readInt(), in.readInt(), InsertIdentity.read(in),
                in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readUTF(), in.readByte());
    }

    /** Spatializer settings without a session. The reply is the applied profile as one byte. */
    static final class Profile {
        final int profile;
        final boolean lfe, manageSystem;

        Profile(DataInputStream in) throws IOException {
            profile = profile(in.readByte());
            lfe = in.readBoolean();
            manageSystem = in.readBoolean();
        }

        static void write(DataOutputStream out, int profile, boolean lfe, boolean manageSystem) throws IOException {
            out.writeByte(RootEngine.PROFILE_ONLY);
            out.writeByte(profile);
            out.writeBoolean(lfe);
            out.writeBoolean(manageSystem);
        }
    }

    static final class Meters {
        final int deviceType;
        final String address;
        final boolean liveEq, levels;

        Meters(DataInputStream in, int mode) throws IOException {
            deviceType = in.readInt();
            address = in.readUTF();
            liveEq = mode == RootEngine.READ_LIVE_EQ;
            levels = !liveEq || in.readBoolean();
        }

        static void write(DataOutputStream out, int deviceType, String address, boolean levels, boolean liveEq)
                throws IOException {
            out.writeByte(liveEq ? RootEngine.READ_LIVE_EQ : RootEngine.READ_METERS);
            out.writeInt(deviceType);
            out.writeUTF(address == null ? "" : address);
            if (liveEq) out.writeBoolean(levels);
        }

        // Null means the adapter had no reading.
        void reply(DataOutputStream out, boolean liveEqSupported, byte[] sample, boolean softwareVolume)
                throws IOException {
            if (liveEq) out.writeBoolean(liveEqSupported);
            out.writeBoolean(sample != null);
            if (sample != null) {
                out.writeBoolean(softwareVolume);
                out.write(sample);
            }
        }
    }
}
