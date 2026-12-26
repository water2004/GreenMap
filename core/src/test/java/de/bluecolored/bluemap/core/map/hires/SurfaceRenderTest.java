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

import com.flowpowered.math.vector.Vector3i;
import de.bluecolored.bluemap.core.map.TextureGallery;
import de.bluecolored.bluemap.core.map.hires.block.BlockRenderPass;
import de.bluecolored.bluemap.core.map.mask.Mask;
import de.bluecolored.bluemap.core.resources.pack.PackVersion;
import de.bluecolored.bluemap.core.resources.pack.resourcepack.ResourcePack;
import de.bluecolored.bluemap.core.storage.compression.Compression;
import de.bluecolored.bluemap.core.storage.file.FileMapStorage;
import de.bluecolored.bluemap.core.world.BlockState;
import de.bluecolored.bluemap.core.world.Chunk;
import de.bluecolored.bluemap.core.world.DimensionType;
import de.bluecolored.bluemap.core.world.LightData;
import de.bluecolored.bluemap.core.world.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Optional comparison using the vanilla 1.21.1 resource pack, never bundled with the mod. */
class SurfaceRenderTest {
    private static final BlockState GRASS = BlockState.fromString("minecraft:grass_block[snowy=false]");
    private static final BlockState DIRT = BlockState.fromString("minecraft:dirt");
    private static final BlockState STONE = BlockState.fromString("minecraft:stone");
    private static final BlockState PLANT = BlockState.fromString("minecraft:short_grass");
    private static final BlockState LOG = BlockState.fromString("minecraft:oak_log[axis=y]");
    private static final BlockState LEAF = BlockState.fromString("minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]");
    private static final BlockState STAIR = BlockState.fromString("minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
    private static final BlockState WATER = BlockState.fromString("minecraft:water[level=0]");

    private enum Terrain implements Chunk {
        FLAT, HILLS, SHORE, WOODS;

        private int height(int x, int z) {
            return this == FLAT ? 64 : 64 + (int) (6 * Math.sin(x * .31) + 5 * Math.cos(z * .28));
        }

        public int getMinY(int x, int z) { return 48; }
        public int getMaxY(int x, int z) { return 90; }

        public BlockState getBlockState(int x, int y, int z) {
            int h = height(x, z);
            if (y < h - 3) return STONE;
            if (y < h) return DIRT;
            if (y == h) return GRASS;
            if (this == FLAT || this == HILLS) return BlockState.AIR;
            if (y <= 62) return WATER;
            if (this == WOODS) {
                if (y == h + 1 && x % 4 == 0) return STAIR;
                int dx = Math.floorMod(x, 8) - 4, dz = Math.floorMod(z, 8) - 4;
                int top = height(x - dx, z - dz) + 6;
                if (dx == 0 && dz == 0 && y < top) return LOG;
                if (dx * dx + dz * dz <= 6 && Math.abs(y - top) <= 1) return LEAF;
            }
            if (y == h + 1 && Math.floorMod(x * 13 + z * 37 + x * z, 5) == 1) return PLANT;
            return BlockState.AIR;
        }

        public LightData getLightData(int x, int y, int z, LightData target) {
            int light = this == SHORE || this == WOODS ? Math.clamp(15 - (63 - y), 1, 15) : 15;
            return target.set(y <= height(x, z) ? 0 : light, 0);
        }

        World world() {
            return (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getChunkAtBlock", "getChunk" -> this;
                        case "getDimensionType" -> DimensionType.OVERWORLD;
                        default -> throw new UnsupportedOperationException(method.toString());
                    });
        }
    }

    private static int gzip(byte[] data) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new GZIPOutputStream(out)) { zip.write(data); }
        return out.size();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MINECRAFT_CLIENT_JAR", matches = ".+")
    void compareVanillaTiles(@TempDir Path root) throws Exception {
        var library = new SurfaceModels(new FileMapStorage(root, Compression.GZIP, true));
        ResourcePack pack = new ResourcePack(new PackVersion(34, 0));
        pack.loadResources(List.of(Path.of("src/main/resourceExtensions"), Path.of(System.getenv("MINECRAFT_CLIENT_JAR"))));
        TextureGallery gallery = new TextureGallery();
        gallery.put(pack.getTextures());
        var pass = new BlockRenderPass(pack, gallery, new RenderSettings() {
            public int getRemoveCavesBelowY() { return 55; }
            public int getCaveDetectionOceanFloor() { return 10000; }
            public boolean isCaveDetectionUsesBlockLight() { return false; }
            public float getAmbientLight() { return 0; }
            public Mask getRenderMask() { return Mask.ALL; }
            public boolean isSaveHiresLayer() { return true; }
            public boolean isRenderTopOnly() { return false; }
        });
        var target = Files.createDirectories(Path.of("build", "surface-test"));
        int referenceSize = 0, compactSize = 0;
        for (Terrain terrain : Terrain.values()) {
            World world = terrain.world();
            var old = new ArrayTileModel(1024);
            var compact = new SurfaceTile(new ArrayTileModel(32), -32, 0, false, library);
            Vector3i min = new Vector3i(-32, 48, 0), max = new Vector3i(-1, 90, 31), origin = new Vector3i(-32, 0, 0);
            pass.render(world, min, max, origin, new TileModelView(old));
            pass.render(world, min, max, origin, compact);
            old.sort();
            var legacy = new ByteArrayOutputStream();
            new PRBMWriter(legacy).write(old);
            var gmc = new ByteArrayOutputStream();
            compact.write(gmc);
            Files.write(target.resolve(terrain + ".gmc"), gmc.toByteArray());
            Files.write(target.resolve(terrain + ".gmm"), Files.readAllBytes(root.resolve("assets/greenmap/models/0.gmm")));
            Files.write(target.resolve(terrain + ".prbm"), legacy.toByteArray());
            int a = gzip(legacy.toByteArray()), b = gzip(gmc.toByteArray());
            System.out.printf("%s %d triangles, gzip %d -> %d (%.2fx)%n", terrain, old.size(), a, b, (double) a / b);
            referenceSize += a;
            compactSize += b;
        }
        try (var pages = Files.list(root.resolve("assets/greenmap/models"))) {
            for (Path page : pages.toList()) compactSize += (int) Files.size(page);
        }
        System.out.printf("Includes catalogue: %d -> %d (%.2fx)%n", referenceSize, compactSize, (double) referenceSize / compactSize);
        assertTrue(referenceSize >= compactSize * 10, "Combined compressed size should decrease by at least 10x");
    }
}
