package io.sunset.heartpair;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Platform-independent two-device wire protocol. All wire fields use canonical ASCII encodings. */
public final class Protocol {
    public static final long TTL_SECONDS = 120;
    public static final long CLOCK_SKEW_SECONDS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PREFIX = "HP1-";

    private Protocol() {}

    public static KeyPair newIdentity() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return generator.generateKeyPair();
    }

    static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] unb64(String value) {
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (!b64(bytes).equals(value)) throw new IllegalArgumentException("Invalid encoding");
        return bytes;
    }

    static PrivateKey privateKey(byte[] encoded) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(encoded));
    }

    public static String code(KeyPair identity) {
        return PREFIX + b64(identity.getPublic().getEncoded());
    }

    private static ECPublicKey publicKey(String code) throws GeneralSecurityException {
        if (code == null || !code.startsWith(PREFIX) || code.length() > 200)
            throw new IllegalArgumentException("Invalid pairing code");
        byte[] encoded = unb64(code.substring(PREFIX.length()));
        ECPublicKey key = (ECPublicKey) KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(encoded));
        if (!Arrays.equals(encoded, key.getEncoded())) throw new IllegalArgumentException("Invalid key encoding");
        return key;
    }

    private static void checkCurve(ECPublicKey local, ECPublicKey peer) {
        ECParameterSpec a = local.getParams();
        ECParameterSpec b = peer.getParams();
        if (!a.getCurve().equals(b.getCurve()) || !a.getGenerator().equals(b.getGenerator()) ||
                !a.getOrder().equals(b.getOrder()) || a.getCofactor() != b.getCofactor())
            throw new IllegalArgumentException("Unexpected curve");
        BigInteger p = ((ECFieldFp) a.getCurve().getField()).getP();
        BigInteger x = peer.getW().getAffineX(), y = peer.getW().getAffineY();
        if (x == null || y == null || x.signum() < 0 || x.compareTo(p) >= 0 ||
                y.signum() < 0 || y.compareTo(p) >= 0 ||
                !y.multiply(y).mod(p).equals(x.pow(3).add(a.getCurve().getA().multiply(x))
                        .add(a.getCurve().getB()).mod(p)))
            throw new IllegalArgumentException("Invalid curve point");
    }

    static Session pair(String ownCode, PrivateKey ownPrivate, String peerCode) throws GeneralSecurityException {
        ECPublicKey local = publicKey(ownCode), peer = publicKey(peerCode);
        checkCurve(local, peer);
        if (local.getW().equals(peer.getW())) throw new IllegalArgumentException("Own pairing code");
        boolean first = ownCode.compareTo(peerCode) < 0;
        String context = "heartpair-v1|" + (first ? ownCode + "|" + peerCode : peerCode + "|" + ownCode);
        byte[] salt = MessageDigest.getInstance("SHA-256").digest(ascii(context));
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ownPrivate);
        agreement.doPhase(peer, true);
        byte[] secret = agreement.generateSecret();
        byte[] prk = mac(salt, secret);
        Arrays.fill(secret, (byte) 0);
        try {
            return new Session(prk, first ? "A-B" : "B-A", first ? "B-A" : "A-B");
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }

    private static byte[] ascii(String text) { return text.getBytes(StandardCharsets.US_ASCII); }

    private static byte[] mac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    // RFC 5869 expand, exactly one SHA-256 output block per independent label.
    private static byte[] expand(byte[] prk, String label) throws GeneralSecurityException {
        byte[] info = ascii("heartpair-v1/" + label);
        byte[] input = Arrays.copyOf(info, info.length + 1);
        input[info.length] = 1;
        return mac(prk, input);
    }

    public static String newId() {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return b64(nonce);
    }

    public static final class Session {
        public final String sendTopic, receiveTopic;
        private final byte[] sendKey, receiveKey;

        private Session(byte[] prk, String out, String in) throws GeneralSecurityException {
            sendTopic = "hp1_" + b64(expand(prk, "topic/" + out));
            receiveTopic = "hp1_" + b64(expand(prk, "topic/" + in));
            sendKey = expand(prk, "authentication/" + out);
            receiveKey = expand(prk, "authentication/" + in);
        }

        public String encode(String kind, String id, long time) throws GeneralSecurityException {
            if (!validKind(kind) || unb64(id).length != 16 || time < 1)
                throw new IllegalArgumentException("Invalid message");
            String body = "HP1." + kind + "." + id + "." + time;
            return body + "." + b64(mac(sendKey, ascii(body)));
        }

        public Message verify(String wire, long now) throws GeneralSecurityException {
            if (wire == null || wire.length() > 140) return null;
            String[] fields = wire.split("\\.", -1);
            if (fields.length != 5 || !"HP1".equals(fields[0]) || !validKind(fields[1])) return null;
            try {
                long timestamp = Long.parseLong(fields[3]);
                if (!Long.toString(timestamp).equals(fields[3]) || timestamp < now - TTL_SECONDS ||
                        timestamp > now + CLOCK_SKEW_SECONDS || unb64(fields[2]).length != 16) return null;
                byte[] signature = unb64(fields[4]);
                String body = wire.substring(0, wire.lastIndexOf('.'));
                if (!MessageDigest.isEqual(mac(receiveKey, ascii(body)), signature)) return null;
                return new Message(fields[1], fields[2], timestamp);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
    }

    private static boolean validKind(String kind) { return "H".equals(kind) || "A".equals(kind); }

    public static final class Message {
        public final String kind, id;
        public final long timestamp;
        private Message(String kind, String id, long timestamp) {
            this.kind = kind;
            this.id = id;
            this.timestamp = timestamp;
        }

        public String replayKey() { return "seen." + kind + "." + id; }
        public long expires() { return timestamp + TTL_SECONDS; }
    }

    /** Persist this expiry before performing a side effect. */
    static boolean firstDelivery(long storedExpiry, long now) {
        return storedExpiry < now;
    }
}
