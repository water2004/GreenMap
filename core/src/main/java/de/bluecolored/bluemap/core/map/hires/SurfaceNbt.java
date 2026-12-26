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

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import de.bluecolored.bluemap.core.world.BlockEntity;
import de.bluecolored.bluemap.core.world.mca.blockentity.BannerBlockEntity;
import de.bluecolored.bluemap.core.world.mca.blockentity.SignBlockEntity;
import de.bluecolored.bluemap.core.world.mca.blockentity.SkullBlockEntity;
import de.bluecolored.bluenbt.NBTWriter;
import de.bluecolored.bluenbt.TagType;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.regex.Pattern;

/** Build public tags from known display fields. Never copy a world compound to the web. */
final class SurfaceNbt {

    private static final Gson GSON = new Gson();
    private static final Pattern SKIN = Pattern.compile("https?://textures\\.minecraft\\.net/texture/[a-fA-F0-9]{32,64}");
    private static final Set<String> TEXT_FIELDS = Set.of(
            "text", "translate", "fallback", "with", "extra", "font", "color",
            "bold", "italic", "underlined", "strikethrough", "obfuscated"
    );

    private SurfaceNbt() {}

    static boolean hasDisplayData(BlockEntity entity) {
        return entity instanceof SignBlockEntity || entity instanceof BannerBlockEntity || entity instanceof SkullBlockEntity;
    }

    static byte[] encode(BlockEntity entity) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (NBTWriter out = new NBTWriter(bytes)) {
            out.beginCompound();
            out.name("id").value(entity.getId().getFormatted());
            if (entity instanceof SignBlockEntity sign) {
                text(out, "front_text", sign.getFrontText());
                text(out, "back_text", sign.getBackText());
            } else if (entity instanceof BannerBlockEntity banner) {
                out.name("patterns").beginList(banner.getPatterns().size(), TagType.COMPOUND);
                for (var pattern : banner.getPatterns()) {
                    out.beginCompound();
                    if (pattern.getPattern() instanceof String name) out.name("pattern").value(name);
                    if (pattern.getColor() instanceof String color) out.name("color").value(color);
                    out.endCompound();
                }
                out.endList();
            } else if (entity instanceof SkullBlockEntity skull && skull.getProfile() != null) {
                for (var property : skull.getProfile().getProperties()) {
                    if (!"textures".equals(property.getName()) || property.getValue() == null) continue;
                    String texture = skinTexture(property.getValue());
                    if (texture == null) continue;
                    out.name("profile").beginCompound();
                    out.name("properties").beginList(1, TagType.COMPOUND);
                    out.beginCompound();
                    out.name("name").value("textures");
                    out.name("value").value(texture);
                    out.endCompound();
                    out.endList();
                    out.endCompound();
                    break;
                }
            }
            out.endCompound();
        }
        return bytes.toByteArray();
    }

    // A texture property can also contain a player id, name, timestamp or arbitrary private data.
    static String skinTexture(String encoded) {
        if (encoded.length() > 16384) return null;
        try {
            JsonElement node = JsonParser.parseString(new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8));
            for (String key : new String[]{"textures", "SKIN", "url"}) {
                if (!node.isJsonObject() || !node.getAsJsonObject().has(key)) return null;
                node = node.getAsJsonObject().get(key);
            }
            if (!node.isJsonPrimitive() || !SKIN.matcher(node.getAsString()).matches()) return null;
            String clean = "{\"textures\":{\"SKIN\":{\"url\":" + node + "}}}";
            return Base64.getEncoder().encodeToString(clean.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException | JsonSyntaxException ignored) {
            return null;
        }
    }

    private static void text(NBTWriter out, String key, SignBlockEntity.TextData text) throws IOException {
        if (text == null) return;
        out.name(key).beginCompound();
        out.name("color").value(text.getColor());
        out.name("has_glowing_text").value((byte) (text.isHasGlowingText() ? 1 : 0));
        out.name("messages").beginList(text.getMessages().size(), TagType.STRING);
        for (Object message : text.getMessages()) {
            JsonElement component;
            try {
                component = message instanceof String json ? JsonParser.parseString(json) : GSON.toJsonTree(message);
            } catch (JsonSyntaxException ignored) {
                component = GSON.toJsonTree(message);
            }
            keepDisplayFields(component);
            out.value(component.toString());
        }
        out.endList();
        out.endCompound();
    }

    private static void keepDisplayFields(JsonElement value) {
        if (value.isJsonObject()) {
            value.getAsJsonObject().entrySet().removeIf(entry -> !TEXT_FIELDS.contains(entry.getKey()));
            value.getAsJsonObject().entrySet().forEach(entry -> keepDisplayFields(entry.getValue()));
        } else if (value.isJsonArray()) {
            value.getAsJsonArray().forEach(SurfaceNbt::keepDisplayFields);
        }
    }
}
