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
package de.bluecolored.bluemap.common.config;

import java.nio.file.Path;

/** Keep configured roots and their relative layout, but isolate every generated file. */
public final class OutputPaths {

    private final Path data, web, outputData, outputWeb;

    public OutputPaths(Path data, Path web) {
        this.data = data.toAbsolutePath().normalize();
        this.web = web.toAbsolutePath().normalize();
        this.outputData = isolated(this.data);
        this.outputWeb = this.web.startsWith(this.data)
                ? outputData.resolve(this.data.relativize(this.web))
                : isolated(this.web);
    }

    public Path directory(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        if (absolute.startsWith(web)) return outputWeb.resolve(web.relativize(absolute));
        if (absolute.startsWith(data)) return outputData.resolve(data.relativize(absolute));
        return isolated(absolute);
    }

    private static Path isolated(Path root) {
        // Use the sibling directory for the standard layout. Keep custom volumes and mounts.
        for (Path parent = root; parent.getFileName() != null; parent = parent.getParent()) {
            if (parent.getFileName().equals(Path.of("bluemap"))) {
                return parent.resolveSibling("greenmap").resolve(parent.relativize(root));
            }
        }
        return root.resolve("greenmap");
    }

    String file(String pattern) {
        // Time format placeholders in the filename may include characters forbidden in a Path.
        int split = Math.max(pattern.lastIndexOf('/'), pattern.lastIndexOf(java.io.File.separatorChar)) + 1;
        return directory(Path.of(pattern.substring(0, split))) + java.io.File.separator + pattern.substring(split);
    }

}
