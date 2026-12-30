package org.leavesmc.leaves;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class RedVeinConfigTestSuite {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"leaves.yml", "Leaves.yml"})
    void moveOnceWithoutRewriting(String filename) throws IOException {
        Path old = directory.resolve(filename);
        Path current = directory.resolve("redvein.yml");
        byte[] content = "# 私有设置\r\nconfig-version: 6\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(old, content);
        boolean posix = Files.getFileStore(old).supportsFileAttributeView("posix");
        var permissions = Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
        if (posix) Files.setPosixFilePermissions(old, permissions);
        assertEquals(current.toFile(), RedVein.prepareConfig(current.toFile()));
        assertTrue(Files.notExists(old));
        assertArrayEquals(content, Files.readAllBytes(current));
        if (posix) assertEquals(permissions, Files.getPosixFilePermissions(current));
        assertEquals(current.toFile(), RedVein.prepareConfig(old.toFile()));
        assertTrue(Files.notExists(old));
        assertArrayEquals(content, Files.readAllBytes(current));
    }

    @Test
    void currentConfigWinsWithoutReplacingEitherFile() throws IOException {
        Path old = Files.writeString(directory.resolve("Leaves.yml"), "old");
        Path current = Files.writeString(directory.resolve("redvein.yml"), "current");
        assertEquals(current.toFile(), RedVein.prepareConfig(old.toFile()));
        assertEquals("old", Files.readString(old));
        assertEquals("current", Files.readString(current));
    }

    @Test
    void ambiguousSourcesRequireExplicitChoice() throws IOException {
        Path lower = Files.writeString(directory.resolve("leaves.yml"), "lower");
        Path upper = directory.resolve("Leaves.yml");
        assumeFalse(Files.exists(upper), "Case-insensitive filesystem");
        Files.writeString(upper, "upper");
        Path target = directory.resolve("redvein.yml");
        assertThrows(IOException.class, () -> RedVein.prepareConfig(target.toFile()));
        assertTrue(Files.notExists(target));
        assertEquals("lower", Files.readString(lower));
        assertEquals("upper", Files.readString(upper));
        assertEquals(target.toFile(), RedVein.prepareConfig(upper.toFile()));
        assertEquals("upper", Files.readString(target));
        assertTrue(Files.notExists(upper));
        assertEquals("lower", Files.readString(lower));
    }

    @Test
    void customAndFreshPathsHaveNoSideEffects() throws IOException {
        Path target = directory.resolve("redvein.yml");
        assertEquals(target.toFile(), RedVein.prepareConfig(target.toFile()));
        Path old = Files.writeString(directory.resolve("leaves.yml"), "legacy");
        Path custom = directory.resolve("instance.yml");
        assertEquals(custom.toFile(), RedVein.prepareConfig(custom.toFile()));
        assertEquals("legacy", Files.readString(old));
        assertTrue(Files.notExists(target));
        assertTrue(Files.notExists(custom));
    }

    @Test
    void doNotRenameDirectories() throws IOException {
        Path old = Files.createDirectory(directory.resolve("leaves.yml"));
        Path target = directory.resolve("redvein.yml");
        assertThrows(IOException.class, () -> RedVein.prepareConfig(target.toFile()));
        assertTrue(Files.isDirectory(old));
        assertTrue(Files.notExists(target));
    }
}
