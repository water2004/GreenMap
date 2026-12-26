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

import de.bluecolored.bluemap.core.map.hires.SurfaceModels.Face;
import de.bluecolored.bluemap.core.world.BlockEntity;
import de.bluecolored.bluemap.core.world.BlockState;
import de.bluecolored.bluemap.core.world.block.BlockNeighborhood;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A tile stores Minecraft chunk columns and indices into a map-wide model catalogue.
 * Resolve one block at a time, reusing the scratch mesh. Geometry stays out of the tile.
 * See docs/surface-tiles.md for the GMC v1 format.
 */
public final class SurfaceTile extends TileModelView {

    public static final int MAGIC = 0x474d4301;

    private final ArrayTileModel scratch;
    private final int originX, originZ;
    private final boolean ambient;
    private final Map<BlockState, Integer> states = new LinkedHashMap<>();
    private final SurfaceModels library;
    private final Map<Face, Face> templates = new LinkedHashMap<>();
    private final Map<Shape, Integer> shapes = new LinkedHashMap<>();
    private final Map<Long, ChunkData> chunks = new LinkedHashMap<>();
    private final Map<Integer, BlockEntity> entities = new LinkedHashMap<>();
    private final BitSet randomOffset = new BitSet();
    private final Stream heights = new Stream(), models = new Stream(), lights = new Stream();
    private final Stream ao = new Stream(), tints = new Stream();
    private final SurfaceOcclusion shading = new SurfaceOcclusion();
    private Face candidate = new Face();
    private int[] modelIds;
    private int extraId = -1;
    private int triangles, blocks, previousTop, previousY, previousTint = -1;

    SurfaceTile(ArrayTileModel scratch, int originX, int originZ, boolean ambient, SurfaceModels library) {
        super(scratch);
        this.scratch = scratch;
        this.library = library;
        this.originX = originX;
        this.originZ = originZ;
        this.ambient = ambient;
    }

    /** Defer the position-dependent plant displacement to keep the template reusable. */
    public void markRandomOffset() {
        randomOffset.set(getStart(), getStart() + getSize());
    }

    public void recordOcclusion(int face, long pattern, int neighbours) {
        if (lit(face)) shading.record(face, pattern, neighbours);
    }

    public void capture(BlockNeighborhood block) {
        if (getSize() != 0)
            capture(block.getX(), block.getY(), block.getZ(), block.getBlockState(), block.getBlockEntity(), block.getProperties().isOccluding());
    }

    void capture(int x, int y, int z, BlockState state, BlockEntity entity) {
        capture(x, y, z, state, entity, false);
    }

    private void capture(int x, int y, int z, BlockState state, BlockEntity entity, boolean occluding) {
        int start = getStart(), end = start + getSize(), visible = 0;
        for (int i = start; i < end; i++) {
            if (lit(i)) visible++;
        }
        if (visible > 0) {
            checkCapacity(visible);
            int cx = x >> 4, cz = z >> 4;
            long key = (long) cx << 32 | (cz & 0xffffffffL);
            ChunkData chunk = chunks.computeIfAbsent(key, k -> new ChunkData(cx, cz));
            int column = (x & 15) << 4 | (z & 15);
            // BlockRenderPass traverses x,z then descending y. Preserve this order
            // across chunk boundaries for stable rendering of transparent faces.
            if (chunk.columns[column]++ == 0) {
                int delta = y - previousTop;
                heights.varInt(delta << 1 ^ delta >> 31);
                previousTop = y;
            } else {
                heights.varInt(previousY - y - 1);
            }
            previousY = y;
            if (SurfaceNbt.hasDisplayData(entity)) entities.put(blocks, entity);
            shading.capture(blocks, x - originX, y, z - originZ, occluding);
            blocks++;

            Face[] ids = new Face[visible];
            boolean paired = (visible & 1) == 0;
            int n = 0, first = -1;
            for (int face = start; face < end; face++) {
                if (!lit(face)) continue;
                ids[n++] = template(face);
                if ((n & 1) == 1) first = face;
                else if (paired && !isQuad(first, face)) paired = false;
            }
            int stateId = states.computeIfAbsent(state, k -> states.size());
            Shape shape = new Shape(stateId << 1 | (occluding ? 1 : 0), paired, ids);
            models.varInt(shapes.computeIfAbsent(shape, k -> shapes.size()));
            first = -1;
            for (int face = start; face < end; face++) {
                if (!lit(face)) continue;
                if (!paired) shade(face);
                else if (first == -1) first = face;
                else {
                    lights.write(light(face));
                    if (shading.pattern(first) == 0) {
                        ao.write((occlusion(first, 0) & 192) | (occlusion(first, 1) & 192) >> 2
                                | (occlusion(first, 2) & 192) >> 4 | occlusion(face, 2) >> 6);
                    }
                    first = -1;
                }
            }
        }
        shading.reset();
        randomOffset.clear();
        reset();
    }

    private boolean lit(int face) {
        return ambient || scratch.sunlight[face] > 0 || scratch.blocklight[face] > 0;
    }

    private void checkCapacity(int count) {
        if (triangles + count > ArrayTileModel.MAX_CAPACITY)
            throw new MaxCapacityReachedException("Too many surface triangles");
    }

    private int light(int face) {
        return scratch.sunlight[face] << 4 | scratch.blocklight[face];
    }

    private int occlusion(int face, int vertex) {
        return (int) (scratch.ao[face * 3 + vertex] * 255) & 255;
    }

    private boolean isQuad(int a, int b) {
        if (light(a) != light(b) || occlusion(a, 0) != occlusion(b, 0) || occlusion(a, 2) != occlusion(b, 1))
            return false;
        // The four vanilla AO levels quantize to 63, 127, 191, 255.
        return (occlusion(a, 0) & occlusion(a, 1) & occlusion(a, 2) & occlusion(b, 2) & 63) == 63;
    }

    private void shade(int face) {
        lights.write(light(face));
        for (int i = 0; i < 3; i++) ao.write(occlusion(face, i));
    }

    private Face template(int face) {
        candidate.pattern = shading.pattern(face);
        candidate.material = scratch.materialIndex[face] << 1 | (randomOffset.get(face) ? 1 : 0);
        System.arraycopy(scratch.position, face * 9, candidate.values, 0, 9);
        System.arraycopy(scratch.uv, face * 6, candidate.values, 9, 6);
        int rgb = 0;
        for (int i = 0; i < 3; i++) rgb = rgb << 8 | ((int) (scratch.color[face * 3 + i] * 255) & 255);
        Face template = templates.get(candidate);
        if (template == null) {
            candidate.tint = rgb;
            template = library.intern(candidate);
            templates.put(template, template);
            if (template == candidate) candidate = new Face();
        }
        if (template.tint != rgb) {
            tints.varInt(triangles - previousTint);
            tints.rgb(rgb);
            previousTint = triangles;
        }
        triangles++;
        return template;
    }

    void prepare() throws IOException {
        if (modelIds == null) {
            modelIds = new int[shapes.size()];
            int index = 0;
            for (Shape shape : shapes.keySet()) modelIds[index++] = library.register(shape.ids);
            // Non-block passes use a separate model in tile-relative space.
            if (scratch.size() > 0) {
                checkCapacity(scratch.size());
                Face[] extras = new Face[scratch.size()];
                for (int i = 0; i < extras.length; i++) {
                    extras[i] = template(i);
                    shade(i);
                }
                extraId = library.register(extras);
            }
        }
        library.publish();
    }

    public void write(OutputStream stream) throws IOException {
        if (modelIds == null) prepare();
        Stream header = new Stream();
        DataOutputStream out = new DataOutputStream(header);
        out.writeInt(MAGIC);
        out.writeInt(originX);
        out.writeInt(originZ);
        header.varInt(triangles);
        header.varInt(states.size());
        for (BlockState state : states.keySet()) {
            byte[] name = state.toString().getBytes(StandardCharsets.UTF_8);
            header.varInt(name.length);
            header.writeBytes(name);
        }
        header.varInt(shapes.size());
        int index = 0;
        for (Shape shape : shapes.keySet()) {
            header.varInt(shape.state);
            header.varInt(modelIds[index++] << 1 | (shape.paired ? 1 : 0));
        }
        header.varInt(extraId + 1);
        header.finishSection(stream);
        header.varInt(chunks.size());
        for (ChunkData chunk : chunks.values()) {
            out.writeInt(chunk.x);
            out.writeInt(chunk.z);
            for (int count : chunk.columns) header.varInt(count);
        }
        header.varInt(entities.size());
        for (var entry : entities.entrySet()) {
            header.varInt(entry.getKey());
            byte[] data = SurfaceNbt.encode(entry.getValue());
            header.varInt(data.length);
            header.writeBytes(data);
        }
        header.finishSection(stream);
        heights.finishSection(stream);
        models.finishSection(stream);
        Stream edges = new Stream();
        shading.writeEdges(edges);
        edges.writeTo(stream);
        if (edges.size() >= 512) stream.flush();
        lights.finishSection(stream);
        ao.writeTo(stream);
        tints.writeTo(stream);
        stream.write(0);
    }

    private record ChunkData(int x, int z, int[] columns) {
        ChunkData(int x, int z) {
            this(x, z, new int[256]);
        }
    }

    private record Shape(int state, boolean paired, Face[] ids) {
        @Override
        public boolean equals(Object obj) {
            return obj instanceof Shape s && state == s.state && paired == s.paired && Arrays.equals(ids, s.ids);
        }

        @Override
        public int hashCode() {
            return 31 * state + Arrays.hashCode(ids);
        }
    }

    static final class Stream extends ByteArrayOutputStream {
        // Different sections have very different symbol distributions. Let deflate
        // start a new coding block without discarding the sliding dictionary.
        void finishSection(OutputStream out) throws IOException {
            writeTo(out);
            if (size() >= 512) out.flush();
            reset();
        }

        void varInt(int value) {
            while ((value & ~127) != 0) {
                write(value | 128);
                value >>>= 7;
            }
            write(value);
        }

        void rgb(int value) {
            write(value >> 16);
            write(value >> 8);
            write(value);
        }
    }
}
