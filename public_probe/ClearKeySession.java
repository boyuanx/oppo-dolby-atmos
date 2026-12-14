package local.audio.atmosprobe;

import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaCryptoException;
import android.media.MediaDrm;
import android.media.MediaDrmException;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

@SuppressWarnings("deprecation")
final class ClearKeySession implements AutoCloseable {
    private static final UUID CLEARKEY = UUID.fromString("e2719d58-a985-b3c9-781a-b030af78d30e");
    private static final UUID COMMON_PSSH = UUID.fromString("1077efec-c0b2-4d02-ace3-3c1e52e2fb4b");
    private static final int BASE64_FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;
    private final byte[] key = new byte[16];
    private final byte[] keyId = new byte[16];
    private final MediaCodec.CryptoInfo info = new MediaCodec.CryptoInfo();
    private final int[] clearSizes = {0};
    private final int[] encryptedSizes = {0};
    private MediaDrm drm;
    private byte[] session;
    private MediaCrypto crypto;
    private Cipher cipher;
    private long sampleNumber;

    static ClearKeySession open() throws IOException {
        ClearKeySession result = new ClearKeySession();
        try {
            result.initialize();
            return result;
        } catch (GeneralSecurityException | MediaDrmException | MediaCryptoException
                | JSONException | RuntimeException e) {
            try {
                result.close();
            } catch (RuntimeException ignored) {
                // Report the initialization failure without exposing request or response data.
            }
            throw new IOException("ClearKey initialization failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void initialize() throws GeneralSecurityException, MediaDrmException, MediaCryptoException,
            JSONException {
        SecureRandom random = new SecureRandom();
        random.nextBytes(key);
        random.nextBytes(keyId);
        cipher = Cipher.getInstance("AES/CTR/NoPadding");
        drm = new MediaDrm(CLEARKEY);
        session = drm.openSession();
        MediaDrm.KeyRequest request = drm.getKeyRequest(session, pssh(), "audio/mp4",
                MediaDrm.KEY_TYPE_STREAMING, null);
        JSONObject requestJson = new JSONObject(new String(request.getData(), StandardCharsets.UTF_8));
        JSONArray kids = requestJson.getJSONArray("kids");
        String encodedKeyId = Base64.encodeToString(keyId, BASE64_FLAGS);
        if (kids.length() != 1 || !encodedKeyId.equals(kids.getString(0))) {
            throw new GeneralSecurityException("ClearKey request did not match the fixture key ID");
        }
        JSONObject keyEntry = new JSONObject().put("kty", "oct").put("kid", encodedKeyId)
                .put("k", Base64.encodeToString(key, BASE64_FLAGS));
        byte[] response = new JSONObject().put("keys", new JSONArray().put(keyEntry)).put("type", "temporary")
                .toString().getBytes(StandardCharsets.UTF_8);
        try {
            drm.provideKeyResponse(session, response);
        } finally {
            Arrays.fill(response, (byte) 0);
        }
        crypto = new MediaCrypto(CLEARKEY, session);
    }

    private byte[] pssh() {
        ByteBuffer box = ByteBuffer.allocate(52);
        box.putInt(box.capacity()).putInt(0x70737368).putInt(0x01000000);
        box.putLong(COMMON_PSSH.getMostSignificantBits()).putLong(COMMON_PSSH.getLeastSignificantBits());
        box.putInt(1).put(keyId).putInt(0);
        return box.array();
    }

    MediaCrypto mediaCrypto() {
        return crypto;
    }

    void queue(MediaCodec codec, int index, ByteBuffer input, int size, long timeUs) throws IOException {
        // Reserve the upper 64 bits for the sample number and the lower 64 bits for the block counter.
        byte[] iv = ByteBuffer.allocate(16).putLong(sampleNumber++).array();
        byte[] plaintext = new byte[size];
        try {
            input.position(0);
            input.get(plaintext);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            input.position(0);
            input.put(cipher.doFinal(plaintext));
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not encrypt the fixture access unit (" + e.getClass().getSimpleName() + ")");
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
        encryptedSizes[0] = size;
        info.set(1, clearSizes, encryptedSizes, keyId, iv, MediaCodec.CRYPTO_MODE_AES_CTR);
        codec.queueSecureInputBuffer(index, 0, info, timeUs, 0);
    }

    @Override
    public void close() {
        Arrays.fill(key, (byte) 0);
        Arrays.fill(keyId, (byte) 0);
        try {
            if (crypto != null) crypto.release();
        } finally {
            if (drm != null) {
                try {
                    if (session != null) drm.closeSession(session);
                } finally {
                    drm.close();
                }
            }
        }
    }
}
