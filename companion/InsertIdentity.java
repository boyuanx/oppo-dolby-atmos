package local.audio.atmos;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** In-memory proof of the last confirmed insert, never a request to select a player. */
final class InsertIdentity {
    final int id, ports;
    // The track includes the player interface, UID/PID, session, format and any reported device.
    final String track;

    InsertIdentity(int id, int ports, String track) {
        this.id = id;
        this.ports = ports;
        this.track = track;
    }

    boolean matches(Players.Result player, int direct) {
        return direct == 0 && player.session > 0 && player.nativeChannels() > 0
                && track.equals(player.reclaimTrack);
    }

    static void write(DataOutputStream out, InsertIdentity value) throws IOException {
        out.writeInt(value == null ? 0 : value.id);
        if (value != null) {
            out.writeByte(value.ports);
            out.writeUTF(value.track);
        }
    }

    static InsertIdentity read(DataInputStream in) throws IOException {
        int id = in.readInt();
        if (id == 0) return null;
        int ports = in.readUnsignedByte();
        String track = in.readUTF();
        if (id < 0 || (ports != 2 && ports != 12) || track.isEmpty())
            throw new IOException("Invalid Studio insert");
        return new InsertIdentity(id, ports, track);
    }
}
