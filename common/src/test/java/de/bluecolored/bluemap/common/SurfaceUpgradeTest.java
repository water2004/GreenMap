/*
 * This file is part of BlueMap, licensed under the MIT License (MIT).
 *
 * Copyright (c) Blue (Lukas Rieger) <https://bluecolored.de>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package de.bluecolored.bluemap.common;

import de.bluecolored.bluemap.common.config.OutputPaths;
import de.bluecolored.bluemap.common.config.storage.SQLConfig;
import de.bluecolored.bluemap.common.web.MapStorageRequestHandler;
import de.bluecolored.bluemap.common.web.http.ChunkedInputStream;
import de.bluecolored.bluemap.common.web.http.ChunkedOutputStream;
import de.bluecolored.bluemap.common.web.http.HttpRequest;
import de.bluecolored.bluemap.common.web.http.HttpStatusCode;
import de.bluecolored.bluemap.core.storage.OutputStreamAction;
import de.bluecolored.bluemap.core.storage.compression.Compression;
import de.bluecolored.bluemap.core.storage.file.FileMapStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceUpgradeTest {

    @Test
    void keepsSharedConfigurationAndIsolatesOutput(@TempDir Path root) throws Exception {
        Path original = root.resolve("bluemap");
        var paths = new OutputPaths(original, original.resolve("web"));
        assertEquals(root.resolve("greenmap"), paths.directory(original));
        assertEquals(root.resolve("greenmap/web/maps"), paths.directory(original.resolve("web/maps")));
        var custom = new OutputPaths(root.resolve("data"), root.resolve("www"));
        assertEquals(root.resolve("data/greenmap"), custom.directory(root.resolve("data")));
        assertEquals(root.resolve("www/greenmap/maps"), custom.directory(root.resolve("www/maps")));
        assertEquals(root.resolve("external/greenmap"), custom.directory(root.resolve("external")));
        assertEquals("greenmap_bluemap_", new SQLConfig().getTablePrefix());
        assertFalse(Files.exists(original));
    }

    @Test
    void upgradeViewerPreservesLocalFiles(@TempDir Path root) throws IOException {
        var viewer = new WebFilesManager(root);
        Files.writeString(root.resolve("index.html"), "previous viewer");
        Files.writeString(root.resolve("sql.php"), "user database settings");
        Files.writeString(root.resolve("settings.json"), "user settings");
        assertTrue(viewer.filesNeedUpdate());
        viewer.updateFiles();
        assertFalse(viewer.filesNeedUpdate());
        assertEquals("user database settings", Files.readString(root.resolve("sql.php")));
        assertEquals("user settings", Files.readString(root.resolve("settings.json")));
        try (var files = Files.list(root.resolve("assets"))) {
            assertTrue(files.anyMatch(path -> path.toString().endsWith(".js")));
        }
    }

    @Test
    void replaceAndServeTile(@TempDir Path root) throws IOException {
        var map = new FileMapStorage(root, Compression.GZIP, true);
        assertFalse(map.hiresTiles().exists(-1, 2));
        OutputStreamAction<IOException> failed = out -> { throw new IOException("test"); };
        assertThrows(IOException.class, () -> map.hiresTiles().write(-1, 2, failed));
        assertFalse(map.hiresTiles().exists(-1, 2));

        byte[] data = {71, 77, 67, 1};
        OutputStreamAction<IOException> save = out -> out.write(data);
        map.hiresTiles().write(-1, 2, save);
        assertTrue(map.hiresTiles().exists(-1, 2));
        var handler = new MapStorageRequestHandler(map);
        for (boolean gzip : new boolean[]{true, false}) {
            String path = "/tiles/0/x-1z2.gmc" + (gzip ? ".gz" : "");
            try (var request = new HttpRequest(InetAddress.getLoopbackAddress(), "GET", path, "HTTP/1.1");
                 var response = handler.handleGet(request)) {
                assertEquals(HttpStatusCode.OK, response.getStatusCode());
                var bytes = new ByteArrayOutputStream();
                try (var out = new ChunkedOutputStream(bytes)) {
                    response.getBody().write(out);
                }
                try (var chunks = new ChunkedInputStream(new ByteArrayInputStream(bytes.toByteArray()));
                     var body = gzip ? new GZIPInputStream(chunks) : chunks) {
                    assertArrayEquals(data, body.readAllBytes());
                }
            }
        }
    }
}
