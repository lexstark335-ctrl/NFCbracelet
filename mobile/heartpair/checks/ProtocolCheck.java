package io.sunset.heartpair;

import java.security.KeyPair;
import java.util.HashMap;
import java.util.Map;

/** Run with assertions independent of Android, networking, third-party libraries or frameworks. */
public final class ProtocolCheck {
    private static final long NOW = 1750000000L;

    private static void check(boolean yes, String reason) {
        if (!yes) throw new AssertionError(reason);
    }

    private static Protocol.Session pair(KeyPair own, KeyPair peer) throws Exception {
        return Protocol.pair(Protocol.code(own), Protocol.privateKey(own.getPrivate().getEncoded()), Protocol.code(peer));
    }

    private static boolean deliver(Protocol.Session receiver, String frame, long now, Map<String, Long> store)
            throws Exception {
        Protocol.Message m = receiver.verify(frame, now);
        if (m == null || !Protocol.firstDelivery(store.getOrDefault(m.replayKey(), 0L), now)) return false;
        store.put(m.replayKey(), m.expires());
        return true;
    }

    public static void main(String[] args) throws Exception {
        KeyPair alice = Protocol.newIdentity(), bob = Protocol.newIdentity(), outsider = Protocol.newIdentity();
        Protocol.Session a = pair(alice, bob), b = pair(bob, alice), stranger = pair(outsider, bob);
        check(a.sendTopic.equals(b.receiveTopic) && b.sendTopic.equals(a.receiveTopic), "directional addresses");
        check(!a.sendTopic.equals(a.receiveTopic) && !a.sendTopic.equals(stranger.sendTopic), "distinct addresses");
        check(a.sendTopic.matches("[A-Za-z0-9_-]{47}"), "relay topic format");
        String id = Protocol.newId(), frame = a.encode("H", id, NOW);
        Map<String, Long> seen = new HashMap<>();
        check(deliver(b, frame, NOW, seen), "Alice to Bob");
        check(!deliver(b, frame, NOW + 1, new HashMap<>(seen)), "replay after restoring saved state");
        check(!deliver(b, frame, NOW + Protocol.TTL_SECONDS, seen), "replay exactly at expiry");
        check(!deliver(b, frame, NOW + Protocol.TTL_SECONDS + 1, new HashMap<>()), "expired");
        check(!deliver(b, frame, NOW - Protocol.CLOCK_SKEW_SECONDS - 1, new HashMap<>()), "future");
        check(b.verify(frame, NOW - Protocol.CLOCK_SKEW_SECONDS) != null, "allowed clock skew");
        check(a.verify(frame, NOW) == null, "reflection");
        check(stranger.verify(frame, NOW) == null, "third identity cannot read as authentic");
        check(b.verify(stranger.encode("H", id, NOW), NOW) == null, "unpaired sender");
        check(b.verify(frame.replace(".H.", ".A."), NOW) == null, "modified type");
        check(b.verify(frame.replace(id, Protocol.newId()), NOW) == null, "modified id");
        check(b.verify(frame.replace(String.valueOf(NOW), String.valueOf(NOW + 1)), NOW) == null, "modified timestamp");
        check(b.verify(frame + "=", NOW) == null && b.verify("bad-format", NOW) == null, "malformed");
        check(b.verify(frame.replace(".H.", ".X."), NOW) == null, "unsupported type");
        String ack = b.encode("A", id, NOW + 1);
        Protocol.Message receipt = a.verify(ack, NOW + 1);
        check(receipt != null && receipt.id.equals(id) && receipt.kind.equals("A"), "acknowledgement bound to id");
        check(deliver(a, ack, NOW + 1, new HashMap<>()), "receipt authenticity");
        check(deliver(a, b.encode("H", Protocol.newId(), NOW), NOW, new HashMap<>()), "Bob to Alice");
        check(pair(alice, bob).sendTopic.equals(a.sendTopic), "restart derives identical session");
        check(pair(Protocol.newIdentity(), bob).verify(ack, NOW + 1) == null, "rotation revokes old pair");
        boolean rejected = false;
        try { pair(alice, alice); } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "reject own code");
        rejected = false;
        try { Protocol.pair(Protocol.code(alice), alice.getPrivate(), "HP1-???"); }
        catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "malformed public code");
        System.out.println("PASS mutual topics, both directions, authenticated ACK, unpaired sender, tampering, expiry, replay, restart, rotation");
    }
}
