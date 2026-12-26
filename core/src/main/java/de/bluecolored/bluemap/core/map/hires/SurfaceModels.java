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
package de.bluecolored.bluemap.core.map.hires;

import de.bluecolored.bluemap.core.storage.ItemStorage;
import de.bluecolored.bluemap.core.storage.MapStorage;
import de.bluecolored.bluemap.core.storage.compression.CompressedInputStream;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * One append-only catalogue per map. Complete pages are immutable. A tile can
 * reference a model only after its page has been published to map storage.
 */
final class SurfaceModels {
    static final int PAGE_SIZE = 1024;
    private static final int MAGIC = 0x474d4d01;
    private final MapStorage storage;
    private final Map<Face, Face> faces = new HashMap<>();
    private final Map<List<Face>, Integer> indices = new HashMap<>();
    private final List<List<Face>> entries = new ArrayList<>();
    private int published;

    SurfaceModels(MapStorage storage) throws IOException {
        this.storage = storage;
        for (int page = 0; ; page++) {
            try (CompressedInputStream source = page(page).read()) {
                if (source == null) break;
                try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(source.decompress())))) {
                    if (in.readInt() != MAGIC) throw new IOException("Invalid GreenMap model page");
                    Face[] table = new Face[count(in, ArrayTileModel.MAX_CAPACITY)];
                    for (int i = 0; i < table.length; i++) {
                        Face face = new Face();
                        face.material = in.readInt();
                        face.tint = in.readInt();
                        face.pattern = in.readLong();
                        for (int j = 0; j < face.values.length; j++) face.values[j] = in.readFloat();
                        table[i] = intern(face);
                    }
                    int size = count(in, PAGE_SIZE);
                    for (int i = 0; i < size; i++) {
                        Face[] model = new Face[count(in, ArrayTileModel.MAX_CAPACITY)];
                        for (int j = 0; j < model.length; j++) model[j] = table[count(in, table.length - 1)];
                        if (register(model) != page * PAGE_SIZE + i) throw new IOException("Duplicate GreenMap model");
                    }
                    if (in.read() != -1) throw new IOException("Trailing model data");
                    if (size < PAGE_SIZE) break;
                }
            }
        }
        published = entries.size();
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int value = in.readInt();
        if (value < 0 || value > max) throw new IOException("Invalid GreenMap model index or size");
        return value;
    }

    private ItemStorage page(int id) {
        return storage.asset("greenmap/models/" + id + ".gmm");
    }

    synchronized void reset() {
        entries.clear();
        indices.clear();
        faces.clear();
        published = 0;
    }

    synchronized Face intern(Face face) {
        return faces.computeIfAbsent(face, key -> key);
    }

    synchronized int register(Face[] model) {
        List<Face> key = List.of(model);
        return indices.computeIfAbsent(key, k -> {
            entries.add(k);
            return entries.size() - 1;
        });
    }

    synchronized void publish() throws IOException {
        while (published < entries.size()) {
            int pageId = published / PAGE_SIZE;
            int start = pageId * PAGE_SIZE;
            int end = Math.min(start + PAGE_SIZE, entries.size());
            List<List<Face>> batch = entries.subList(start, end);
            Map<Face, Integer> table = new LinkedHashMap<>();
            for (List<Face> model : batch) {
                for (Face face : model) table.computeIfAbsent(face, key -> table.size());
            }

            // Build the compressed page before the atomic asset write.
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
                out.writeInt(MAGIC);
                out.writeInt(table.size());
                for (Face face : table.keySet()) {
                    out.writeInt(face.material);
                    out.writeInt(face.tint);
                    out.writeLong(face.pattern);
                    for (float value : face.values) out.writeFloat(value);
                }
                out.writeInt(batch.size());
                for (List<Face> model : batch) {
                    out.writeInt(model.size());
                    for (Face face : model) out.writeInt(table.get(face));
                }
            }
            page(pageId).write(bytes::writeTo);
            published = end;
        }
    }

    /** Tint is a default. Different biome colours use sparse per-instance overrides. */
    static final class Face {
        int material, tint;
        long pattern;
        final float[] values = new float[15];

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Face f && material == f.material && pattern == f.pattern && Arrays.equals(values, f.values);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * material + Long.hashCode(pattern)) + Arrays.hashCode(values);
        }
    }
}
