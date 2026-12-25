package com.yofc.iot.component.impl;

import static com.yofc.iot.component.impl.H2MVStoreDriver.resolveFile;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.h2.mvstore.MVStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class H2MVStoreDriverTest {

    @TempDir
    Path root;

    @Test
    void metatypeDefaultFollowsTheConfiguredDirectoryEvenWithAnOldStore() throws Exception {
        String file = (String) H2MVStoreDriver.Config.class.getDeclaredMethod("file").getDefaultValue();
        assertEquals("${kura.data}/tagdata", file);
        Path legacy = Files.createFile(this.root.resolve("legacy"));
        for (String directory : new String[] { "data", "site A/data" }) {
            Path data = this.root.resolve(directory);
            assertEquals(data.resolve("tagdata"), resolveFile(file, data.toString(), legacy));
        }
    }

    @Test
    void missingAndBlankOptionsUseTheDefault() throws IOException {
        for (String file : new String[] { null, "", "  " }) {
            assertEquals(this.root.resolve("tagdata"), resolveFile(file, this.root.toString(), this.root.resolve("old")));
        }
    }

    @Test
    void neverCreatesAnEmptyStoreInTheWorkingDirectoryByAccident() {
        for (String data : new String[] { null, "", "  " }) {
            assertThrows(IOException.class, () -> resolveFile("${kura.data}/tagdata", data, this.root.resolve("old")));
        }
    }

    @Test
    void oldDefaultWithNoFileUsesKuraWithoutCreatingTheOldDirectory() throws IOException {
        Path legacy = this.root.resolve("old/tagdata");
        assertEquals(this.root.resolve("tagdata"), resolveFile(legacy.toString(), this.root.toString(), legacy));
        assertFalse(Files.exists(legacy.getParent()));
    }

    @Test
    void oldSnapshotKeepsItsOriginalMapWhenBothFilesExist() throws IOException {
        Path legacy = this.root.resolve("original");
        for (Path file : new Path[] { legacy, this.root.resolve("tagdata") }) {
            try (MVStore store = MVStore.open(file.toString())) {
                store.openMap("custom").put("source", file.getFileName().toString());
                store.commit();
            }
        }
        Path reopened = resolveFile(legacy.toString(), this.root.toString(), legacy);
        try (MVStore store = MVStore.open(reopened.toString())) {
            assertEquals("original", store.openMap("custom").get("source"));
        }
    }

    @Test
    @EnabledOnOs({ OS.LINUX, OS.MAC })
    void aBrokenLegacyLinkMustNotSilentlySwitchDatabases() throws IOException {
        Path link = Files.createSymbolicLink(this.root.resolve("old"), this.root.resolve("unmounted"));
        assertThrows(IOException.class, () -> resolveFile(link.toString(), this.root.toString(), link));
        assertFalse(Files.exists(this.root.resolve("tagdata")));
    }

    @Test
    void paddedDefaultUsesTheConfiguredDataDirectoryVerbatim() throws IOException {
        Path data = this.root.resolve("site A/data ");
        String file = " \t${kura.data}/tagdata \n";
        assertEquals(data.resolve("tagdata"), resolveFile(file, data.toString(), this.root.resolve("old")));
        assertThrows(IOException.class, () -> resolveFile(file, null, this.root.resolve("old")));
    }

    @Test
    void paddedOldDefaultOnlyFallsBackWhenTheOriginalIsAbsent() throws IOException {
        Path legacy = this.root.resolve("old");
        String file = "  " + legacy + " ";
        assertEquals(this.root.resolve("tagdata"), resolveFile(file, this.root.toString(), legacy));
        Files.createFile(legacy);
        assertEquals(legacy.toRealPath(), resolveFile(file, this.root.toString(), legacy));
    }

    @Test
    void newCustomPathsKeepInternalSpaces() throws IOException {
        Path file = this.root.resolve("line 1/site A");
        assertEquals(file, resolveFile("  " + file + "  ", null, this.root.resolve("old")));
    }

    @Test
    @EnabledOnOs({ OS.LINUX, OS.MAC })
    void existingNameWithTrailingSpaceWinsEvenWhenBothStoresExist() throws IOException {
        Path padded = this.root.resolve("site A ");
        for (Path file : new Path[] { padded, this.root.resolve("site A") }) {
            try (MVStore store = MVStore.open(file.toString())) {
                store.openMap("custom").put("name", file.getFileName().toString());
                store.commit();
            }
        }
        Path file = resolveFile(padded.toString(), null, this.root.resolve("old"));
        try (MVStore store = MVStore.open(file.toString())) {
            assertEquals("site A ", store.openMap("custom").get("name"));
        }
    }

    @Test
    @EnabledOnOs({ OS.LINUX, OS.MAC })
    void brokenLiteralLinkWithTrailingSpaceMustNotRedirectToAnotherStore() throws IOException {
        Path link = Files.createSymbolicLink(this.root.resolve("site "), this.root.resolve("unmounted"));
        Files.createFile(this.root.resolve("site"));
        assertThrows(IOException.class, () -> resolveFile(link.toString(), null, this.root.resolve("old")));
    }

    @Test
    void customPathsRemainLiteralAndDoNotRequireADataDirectory() throws IOException {
        for (String file : new String[] { "/var/kura/other", "relative/line 1", "tagdata", "${kura.data}/other" }) {
            assertEquals(Path.of(file), resolveFile(file, null, this.root.resolve("old")));
        }
    }
}
