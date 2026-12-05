package com.volmit.rift.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class WorldDirectoryMoveTest {
    @Test
    void movesAWorldDirectoryWithItsFiles(@TempDir Path root) throws Exception {
        Path source = Files.createDirectories(root.resolve("world/dimensions/rift/example/region"));
        Files.writeString(source.resolve("r.0.0.mca"), "chunk");
        Path target = root.resolve("trash/entry");
        Files.createDirectories(target.getParent());

        WorldLifecycleService.moveDirectory(source.getParent(), target);

        assertThat(target.resolve("region/r.0.0.mca")).hasContent("chunk");
        assertThat(source.getParent()).doesNotExist();
    }

    @Test
    void failuresOtherThanAccessDeniedAreReportedWithoutRetrying(@TempDir Path root) {
        long started = System.nanoTime();
        assertThatThrownBy(() -> WorldLifecycleService.moveDirectory(root.resolve("missing"), root.resolve("target")))
                .isInstanceOf(NoSuchFileException.class);
        assertThat(System.nanoTime() - started).isLessThan(500_000_000L);
    }
}
