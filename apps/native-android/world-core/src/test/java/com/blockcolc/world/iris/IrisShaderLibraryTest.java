package com.blockcolc.world.iris;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class IrisShaderLibraryTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static byte[] archive(String path) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(path));
            zip.write("void main() {}".getBytes("UTF-8"));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    @Test public void importsSelectsAndRemovesWithoutTouchingOtherOptions() throws Exception {
        File game = tmp.newFolder();
        IrisShaderLibrary library = new IrisShaderLibrary(game);
        byte[] pack = archive("Bundle/shaders/world0/composite.fsh");
        String name = library.install(new ByteArrayInputStream(pack), "Test.zip");
        assertEquals("Test", IrisShaderLibrary.displayName(name));
        assertEquals(name, library.install(new ByteArrayInputStream(pack), "renamed.zip"));
        assertEquals(Collections.singletonList(name), library.installed());
        File config = new File(game, "config/iris.properties");
        assertTrue(config.getParentFile().mkdir());
        Files.writeString(config.toPath(), "maxShadowRenderDistance=8\n");
        library.select(name);
        assertEquals(name, new IrisShaderLibrary(game).selected());
        library.remove(name);
        assertEquals("", library.selected());
        assertTrue(library.installed().isEmpty());
        assertTrue(Files.readString(config.toPath()).contains("maxShadowRenderDistance=8"));
    }

    @Test public void rejectsCorruptionAndEscapingNamesBeforePublishing() throws Exception {
        IrisShaderLibrary library = new IrisShaderLibrary(tmp.newFolder());
        for (byte[] bytes : Arrays.asList(new byte[]{1,2,3}, archive("readme.txt"), archive("../shaders/final.fsh"))) {
            try { library.install(new ByteArrayInputStream(bytes), "bad.zip"); fail(); }
            catch (IOException expected) { assertTrue(library.installed().isEmpty()); }
        }
        try { library.remove("../file"); fail(); } catch (IOException expected) { }
    }
}
