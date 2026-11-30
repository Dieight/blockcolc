package com.blockcolc.iris;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Run with the bridge's 26.2 development classpath and a fresh fixture directory. */
public final class EarlySceneDecodeTest {
    private static String object(Path directory, String suffix, byte[] data) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        Files.write(directory.resolve(hash + suffix), data);
        return hash;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Path profile = Path.of(args[0]);
        Path control = profile.resolve("bridge");
        Path objects = Files.createDirectories(control.resolve("objects"));
        Files.writeString(profile.resolve("options.txt"), "renderDistance:4\n");
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.writeInt(0x42435331);
            out.writeShort(1);
            out.writeUTF("minecraft:stone");
            out.writeShort(4096);
            out.writeShort(0);
        }
        String blocks = object(objects, ".blocks", buffer.toByteArray());
        String manifest = """
            {"format":1,"sections":[{"x":2,"y":0,"z":3,"hash":"%s"}],
             "camera":{"x":32,"y":4,"z":48},"witnessX":32,"witnessY":0,"witnessZ":48}
            """.formatted(blocks);
        String revision = object(objects, ".json", manifest.getBytes(StandardCharsets.UTF_8));
        Files.writeString(control.resolve("current"), revision);
        var world = new ViewWorld(control, profile.resolve("save"));
        String ownership = Files.readString(control.resolve("owned.json"));
        check(world.takeEarlyDecode(revision, 4) == null, "default path populated a cache");
        world.startEarlyDecode().get(10, TimeUnit.SECONDS);
        check(world.takeEarlyDecode(revision, 4) != null, "matching viewport missed");
        check(world.takeEarlyDecode(revision, 4) == null, "result was consumed twice");

        world.startEarlyDecode().get(10, TimeUnit.SECONDS);
        check(world.takeEarlyDecode("0".repeat(64), 4) == null, "accepted superseded manifest");
        check(!world.waitingForEarlyDistance(), "superseded manifest caused a delay");
        world.startEarlyDecode().get(10, TimeUnit.SECONDS);
        check(world.takeEarlyDecode(revision, 10) == null && world.waitingForEarlyDistance(), "provisional radius used");
        check(world.takeEarlyDecode(revision, 4) != null && !world.waitingForEarlyDistance(), "settled view missed");
        world.startEarlyDecode().get(10, TimeUnit.SECONDS);
        check(world.takeEarlyDecode(revision, 8) == null, "accepted another server view distance");
        check(world.takeEarlyDecode(revision, 8) == null && !world.waitingForEarlyDistance(), "stable mismatch retried twice");
        world.startEarlyDecode().get(10, TimeUnit.SECONDS);
        check(world.takeEarlyDecode(revision, 10) == null && world.waitingForEarlyDistance(), "expected initial retry");
        check(world.takeEarlyDecode("0".repeat(64), 4) == null && !world.waitingForEarlyDistance(), "reused changed pointer after retry");
        world.startEarlyDecode();
        world.cancelEarlyDecode();
        check(world.takeEarlyDecode(revision, 4) == null, "cancelled result was available");
        Files.write(objects.resolve(blocks + ".blocks"), new byte[]{1,2,3});
        try {
            world.startEarlyDecode().get(10, TimeUnit.SECONDS);
            throw new AssertionError("unverified block object was decoded");
        } catch (ExecutionException expected) {
            check(expected.getCause().getMessage().contains("checksum"), "unexpected decode error");
        }
        check(world.takeEarlyDecode(revision, 4) == null, "corrupt result was available");
        check(!world.waitingForEarlyDistance(), "corrupt result delayed authoritative loading");
        check(ownership.equals(Files.readString(control.resolve("owned.json"))) && !Files.exists(profile.resolve("save")),
            "read-only preparation modified world ownership or save files");
        System.out.println("Early scene decode checks passed");
    }
}
