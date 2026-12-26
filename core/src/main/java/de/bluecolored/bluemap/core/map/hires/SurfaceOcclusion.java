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

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Most of the neighbours used for corner shading are themselves visible blocks.
 * Share sampling patterns across templates and record just the missing neighbours
 * at tile edges or behind the surface. No hidden block states or NBT are needed.
 */
final class SurfaceOcclusion {

    final Map<Long, Integer> patterns = new LinkedHashMap<>();
    private final Set<Long> occluders = new HashSet<>();
    private int[] faces = new int[64];
    private int usedFaces, neighbours;
    private long[] positions = new long[256];
    private int[] indices = new int[256], masks = new int[256];
    private int count;

    void record(int face, long samples, int mask) {
        if (face >= faces.length) faces = Arrays.copyOf(faces, face * 2);
        faces[face] = patterns.computeIfAbsent(samples, k -> patterns.size() + 1);
        usedFaces = Math.max(usedFaces, face + 1);
        neighbours |= mask;
    }

    int pattern(int face) {
        return face < usedFaces ? faces[face] : 0;
    }

    void capture(int index, int x, int y, int z, boolean occluding) {
        long key = x * 65536L + (long) y * 4294967296L + z;
        if (occluding) occluders.add(key);
        if (neighbours == 0) return;
        if (count == masks.length) {
            indices = Arrays.copyOf(indices, count * 2);
            positions = Arrays.copyOf(positions, count * 2);
            masks = Arrays.copyOf(masks, count * 2);
        }
        positions[count] = key;
        indices[count] = index;
        masks[count++] = neighbours;
    }

    void reset() {
        Arrays.fill(faces, 0, usedFaces, 0);
        usedFaces = neighbours = 0;
    }

    void writeEdges(SurfaceTile.Stream out) {
        int previous = -1;
        for (int i = 0; i < count; i++) {
            int edges = 0;
            for (int mask = masks[i]; mask != 0; mask &= mask - 1) {
                int bit = Integer.numberOfTrailingZeros(mask);
                int dx = bit / 9 - 1, dy = bit / 3 % 3 - 1, dz = bit % 3 - 1;
                if (occluders.add(positions[i] + dx * 65536L + dy * 4294967296L + dz))
                    edges |= 1 << bit;
            }
            if (edges == 0) continue;
            out.varInt(indices[i] - previous);
            out.varInt(edges);
            previous = indices[i];
        }
        out.varInt(0);
    }
}
