package local.audio.storelab;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.HexFormat;

// Test-only consumer. No native libraries or Android platform codec classes.
public class Test extends Activity {
    private TextView text;
    private void report(String result) {
        Log.i("StoreLab", result);
        runOnUiThread(() -> text.setText(result));
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        text = new TextView(this);
        text.setPadding(48, 128, 48, 48);
        text.setTextIsSelectable(true);
        setContentView(text);
        String arg = getIntent().getStringExtra("sample");
        String sample = "tone".equals(arg) || "surround".equals(arg) ? arg : "joc";
        int port = getIntent().getIntExtra("port", 0);
        if (port < 1024 || port > 65535) {
            report("Run with a local lab worker.");
            return;
        }
        report("Checking " + sample + " through the local test worker");
        new Thread(() -> runTest(sample, port)).start();
    }

    private void runTest(String sample, int port) {
        try (Socket socket = new Socket(); InputStream audio = getAssets().open(sample + ".ec3")) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(30000);
            long sent = audio.transferTo(socket.getOutputStream());
            socket.shutdownOutput();
            DataInputStream data = new DataInputStream(socket.getInputStream());
            int worker = data.readInt();
            int bytes = data.readInt();
            if (bytes <= 0 || bytes > 16 * 1024 * 1024) throw new IOException("Invalid output size");
            byte[] buffer = new byte[65536];
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (int left = bytes; left > 0;) {
                int size = Math.min(left, buffer.length);
                data.readFully(buffer, 0, size);
                hash.update(buffer, 0, size);
                left -= size;
            }
            report("sample=" + sample + " client=" + android.os.Process.myPid()
                + " worker=" + worker + " sent=" + sent + " received=" + bytes
                + " sha256=" + HexFormat.of().formatHex(hash.digest()));
        } catch (Exception error) { report("Failed: " + error); }
    }
}
