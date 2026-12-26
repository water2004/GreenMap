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

import de.bluecolored.bluemap.core.world.BlockEntity;
import de.bluecolored.bluemap.core.world.BlockState;
import de.bluecolored.bluemap.core.world.mca.MCAUtil;
import de.bluecolored.bluemap.core.world.mca.data.LenientBlockEntityArrayDeserializer;
import de.bluecolored.bluenbt.NBTReader;
import de.bluecolored.bluenbt.NBTWriter;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceTileTest {

    private static final BlockState GRASS = BlockState.fromString("minecraft:grass_block[snowy=false]");

    @Test
    void surfaceRoundTrip() throws IOException {
        ArrayTileModel model = new ArrayTileModel(4);
        SurfaceTile tile = new SurfaceTile(model, -30, 2, false);
        ArrayTileModel expected = new ArrayTileModel(4);
        // The default translated BlueMap grid intersects several Minecraft chunks.
        for (int i = 0; i < 3; i++) {
            int x = i == 2 ? 1 : -30;
            int y = i == 0 ? 320 : -64;
            int z = i == 2 ? 33 : 2;
            int material = i == 2 ? 0 : 42;
            tile.initialize();
            triangle(tile, material, 0, 0);
            triangle(tile, material, i == 0 ? 0 : 15, 9);
            tile.capture(x, y, z, GRASS, i == 0 ? sign() : null);
            assertEquals(0, model.size());
            triangle(new TileModelView(expected), material, i == 0 ? 0 : 15, 9);
            expected.translate(i, 1, x + 30, y, z - 2);
        }
        // Geometry from non-block passes must also survive.
        triangle(tile.initialize(), 3, 0, 0);
        triangle(new TileModelView(expected), 3, 0, 0);
        byte[] data = encode(tile);
        byte[] legacy = prbm(expected);
        assertEquals(SurfaceTile.MAGIC, java.nio.ByteBuffer.wrap(data).getInt());
        assertTrue(new String(data, StandardCharsets.UTF_8).contains(GRASS.toString()));
        assertFalse(new String(data, StandardCharsets.UTF_8).contains("private"));
        Path target = Path.of("build", "surface-test");
        Files.createDirectories(target);
        Files.write(target.resolve("tile.gmc"), data);
        Files.write(target.resolve("tile.prbm"), legacy);
    }

    @Test
    void emptyOrDarkTile() throws IOException {
        ArrayTileModel model = new ArrayTileModel(2);
        SurfaceTile tile = new SurfaceTile(model, 0, 0, false);
        triangle(tile, 1, 0, 0);
        tile.capture(0, -1, 0, GRASS, sign());
        byte[] empty = encode(tile);
        assertFalse(new String(empty, StandardCharsets.UTF_8).contains("minecraft"));
        assertEquals(20, empty.length);
        SurfaceTile ambient = new SurfaceTile(model, 0, 0, true);
        triangle(ambient, 1, 0, 0);
        ambient.capture(0, -1, 0, GRASS, null);
        assertTrue(encode(ambient).length > empty.length);
    }

    @Test
    void onlyDisplayNbt() throws IOException {
        BlockEntity entity = sign();
        byte[] data = SurfaceNbt.encode(entity);
        try (NBTReader reader = new NBTReader(data)) {
            reader.beginCompound();
            assertEquals("minecraft:sign", reader.nextString());
            assertEquals("front_text", reader.name());
            reader.beginCompound();
            assertEquals("blue", reader.nextString());
            assertEquals(0, reader.nextByte());
            assertEquals(1, reader.beginList());
            assertEquals("{\"text\":\"Hello\"}", reader.nextString());
            reader.endList();
            reader.endCompound();
            assertFalse(reader.hasNext());
            reader.endCompound();
        }
    }

    @Test
    void skullOnlyExposesTheSkin() {
        String url = "https://textures.minecraft.net/texture/" + "a".repeat(64);
        String textures = "\"textures\":{\"SKIN\":{\"url\":\"" + url + "\"}}";
        String payload = "{\"profileId\":\"private\"," + textures + "}";
        String clean = SurfaceNbt.skinTexture(Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8)));
        assertEquals("{" + textures + "}", new String(Base64.getDecoder().decode(clean), StandardCharsets.UTF_8));
        assertNull(SurfaceNbt.skinTexture("invalid@"));
    }

    private static BlockEntity sign() throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (NBTWriter out = new NBTWriter(data)) {
            out.beginList(1);
            out.beginCompound();
            out.name("id").value("minecraft:sign");
            out.name("front_text").beginCompound();
            out.name("color").value("blue");
            out.name("messages").beginList(1);
            out.value("{\"text\":\"Hello\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"private\"}}");
            out.endList();
            out.endCompound();
            for (String name : new String[]{"Command", "Items", "PublicBukkitValues", "mod:data"}) {
                out.name(name).value("private");
            }
            out.endCompound();
            out.endList();
        }
        try (NBTReader in = new NBTReader(data.toByteArray())) {
            return new LenientBlockEntityArrayDeserializer(MCAUtil.BLUENBT).read(in)[0];
        }
    }

    @Test
    void compressedTerrainSize() throws IOException {
        ArrayTileModel scratch = new ArrayTileModel(2);
        SurfaceTile tile = new SurfaceTile(scratch, 2, 2, false);
        ArrayTileModel mesh = new ArrayTileModel(2048);
        TileModelView view = new TileModelView(mesh);
        for (int x = 2; x < 34; x++) {
            for (int z = 2; z < 34; z++) {
                int y = 64 + (int) (4 * Math.sin(x * 0.3) + 3 * Math.cos(z * 0.4));
                tile.initialize();
                view.initialize();
                for (TileModelView target : new TileModelView[]{tile, view}) {
                    int i = target.add(2);
                    target.getTileModel().setPositions(i, 0, 1, 1, 1, 1, 1, 1, 1, 0)
                            .setUvs(i, 0, 1, 1, 1, 1, 0);
                    target.getTileModel().setPositions(i + 1, 0, 1, 1, 1, 1, 0, 0, 1, 0)
                            .setUvs(i + 1, 0, 1, 1, 0, 0, 0);
                    for (int f = i; f < i + 2; f++) {
                        target.getTileModel().setSunlight(f, 15).setBlocklight(f, 0)
                                .setColor(f, 0.4f, 0.9f, 0.2f).setAOs(f, 1, 1, 1).setMaterialIndex(f, 3);
                    }
                }
                view.translate(x - 2, y, z - 2);
                tile.capture(x, y, z, GRASS, null);
            }
        }
        int oldBytes = gzip(prbm(mesh)), newBytes = gzip(encode(tile));
        System.out.printf("32x32 terrain, gzip: PRBM %d B, GMC %d B, %.2fx%n", oldBytes, newBytes, (double) oldBytes / newBytes);
        assertTrue(newBytes * 10 <= oldBytes);
    }

    private static void triangle(TileModelView view, int material, int sky, int block) {
        int i = view.add(1);
        view.getTileModel().setPositions(i, 0, 0, 0, 0.35f, 1, 0, 1, 0, 1)
                .setUvs(i, 0, 0, 0.1f, 1, 1, 0).setColor(i, 1, 0.5f, 0.3f)
                .setAOs(i, 1, 0.75f, 0.25f).setMaterialIndex(i, material)
                .setSunlight(i, sky).setBlocklight(i, block);
    }

    private static int gzip(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(data);
        }
        return out.size();
    }

    private static byte[] encode(SurfaceTile tile) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        tile.write(out);
        return out.toByteArray();
    }

    private static byte[] prbm(ArrayTileModel model) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        model.sort();
        new PRBMWriter(out).write(model);
        return out.toByteArray();
    }

}
