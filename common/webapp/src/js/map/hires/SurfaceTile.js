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
import {BufferAttribute, BufferGeometry} from "three";

const MAX_TRIANGLES = 1000000;
const utf8 = new TextDecoder();

function check(ok) {
    if (!ok) throw new Error("Invalid GMC surface tile");
}

class Reader {
    constructor(buffer, offset) {
        this.view = new DataView(buffer, offset);
        this.pos = 0;
    }

    int() {
        const n = this.view.getInt32(this.pos);
        this.pos += 4;
        return n;
    }

    uint(max = 0xffffffff) {
        let n = 0;
        for (let shift = 0; shift <= 28; shift += 7) {
            const b = this.view.getUint8(this.pos++);
            n += (b & 127) * 2 ** shift;
            if (b < 128) {
                check(n <= max);
                return n;
            }
        }
        throw new Error("Invalid GMC varint");
    }

    bytes(length) {
        const data = new Uint8Array(this.view.buffer, this.view.byteOffset + this.pos, length);
        this.pos += length;
        return data;
    }

    value() {
        const f = this.view.getFloat32(this.pos);
        this.pos += 4;
        check(Number.isFinite(f));
        return f;
    }
}

// Same low 24 bits and float rounding as ResourceModelRenderer.hashToFloat.
function plantOffset(x, z, seed) {
    const h = Math.imul(x, 73428767) ^ Math.imul(z, 4382893) ^ Math.imul(seed, 457);
    return Math.fround(((Math.imul(h, h + 456149) & 0xffffff) / 0x1000000 - 0.5) * 0.75);
}

// Each BlueMap tile intersects several 16x16 chunks. Merge their column
// directories in the renderer's original x,z order for transparent materials.
function readBlocks(input, total, shapes) {
    const chunks = [], columns = [];
    let blocks = 0;
    for (let n = input.uint(total); n > 0; n--) {
        const chunk = {x: input.int(), z: input.int(), size: 0, nbt: new Map()};
        for (let c = 0; c < 256; c++) {
            const count = input.uint(total - blocks);
            if (count === 0) continue;
            const x = chunk.x * 16 + (c >> 4), z = chunk.z * 16 + (c & 15);
            columns.push({chunk, x, z, count, start: chunk.size});
            chunk.size += count;
            blocks += count;
        }
        check(chunk.size > 0);
        chunk.coords = new Int32Array(chunk.size * 3);
        chunk.states = new Uint32Array(chunk.size);
        chunks.push(chunk);
    }
    columns.sort((a, b) => a.x - b.x || a.z - b.z);
    const tags = new Map();
    for (let n = input.uint(blocks); n > 0; n--) {
        const block = input.uint(blocks - 1);
        tags.set(block, input.bytes(input.uint()).slice());
    }
    let top = 0, block = 0;
    for (const {chunk, x, z, count, start} of columns) {
        const delta = input.uint();
        top += (delta >>> 1) ^ -(delta & 1);
        let y = top;
        for (let i = start; i < start + count; i++, block++) {
            if (i !== start) y -= input.uint() + 1;
            chunk.coords[i * 3] = x;
            chunk.coords[i * 3 + 1] = y;
            chunk.coords[i * 3 + 2] = z;
            if (tags.has(block)) chunk.nbt.set(i, tags.get(block));
        }
    }
    const instances = new Uint32Array(blocks);
    let remaining = total;
    block = 0;
    for (const {chunk, count, start} of columns) {
        for (let i = start; i < start + count; i++) {
            const id = input.uint(shapes.length - 1);
            instances[block++] = id;
            const shape = shapes[id];
            remaining -= shape.ids.length;
            check(remaining >= 0);
            chunk.states[i] = shape.state;
            shape.uses++;
        }
    }
    return {chunks, columns, instances, remaining};
}

// Each model samples the same rotated neighbours for every copy of a quad.
function readPattern(input) {
    let bits = input.view.getBigUint64(input.pos);
    input.pos += 8;
    if (!bits) return null;
    const offsets = [];
    for (let i = 0; i < 12; i++, bits >>= 5n) {
        const id = Number(bits & 31n);
        check(id <= 27);
        if (id) offsets.push({bit: id - 1, weight: 1 << (6 - 2 * Math.floor(i / 3))});
    }
    check(bits === 0n && offsets.length > 0);
    return offsets;
}

const PAGE_SIZE = 1024;

// Pages contain only reusable resource models. Their indices remain stable across restarts.
export function decodeSurfaceModels(buffer) {
    const input = new Reader(buffer, 0);
    check(input.int() === 0x474d4d01);
    const faces = [], models = [];
    const count = input.int();
    check(count > 0 && count <= MAX_TRIANGLES && count * 76 <= buffer.byteLength);
    for (let i = 0; i < count; i++) {
        const material = input.int(), tint = input.int();
        const pattern = readPattern(input);
        const values = new Float32Array(15);
        for (let j = 0; j < 15; j++) values[j] = input.value();
        const rgb = [tint >>> 16, (tint >>> 8) & 255, tint & 255];
        faces.push({material: material >>> 1, random: material & 1, rgb, pattern, values});
    }
    const size = input.int();
    check(size > 0 && size <= PAGE_SIZE);
    for (let i = 0; i < size; i++) {
        const model = [], length = input.int();
        check(length > 0 && length <= MAX_TRIANGLES);
        for (let j = 0; j < length; j++) {
            const face = faces[input.int()];
            check(face);
            model.push(face);
        }
        models.push(model);
    }
    check(input.pos === buffer.byteLength);
    return models;
}

export class SurfaceModelLoader {
    constructor(path) {
        this.path = path;
        this.pages = new Map();
        this.pending = new Map();
    }

    async loadPage(page, required) {
        const cached = this.pages.get(page);
        if (cached && cached.length >= required) return;
        if (this.pending.has(page)) {
            await this.pending.get(page);
            return this.loadPage(page, required);
        }
        const fetchPage = async () => {
            const url = this.path + page + ".gmm?min=" + required;
            const response = await fetch(url, {cache: "no-cache"});
            if (!response.ok) throw new Error("Failed to load GreenMap models: " + response.status);
            let bytes = await response.arrayBuffer();
            // Map assets are self-compressed, independent of the tile storage codec.
            if (new DataView(bytes).getUint16(0) === 0x1f8b) {
                const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"));
                bytes = await new Response(stream).arrayBuffer();
            }
            const models = decodeSurfaceModels(bytes);
            check(models.length >= required);
            this.pages.set(page, models);
        };
        this.pending.set(page, fetchPage());
        try {
            await this.pending.get(page);
        } finally {
            this.pending.delete(page);
        }
    }

    async decode(buffer) {
        const header = readHeader(buffer);
        await Promise.all([...header.required].map(([page, count]) => this.loadPage(page, count)));
        return buildGeometry(header, this.pages);
    }
}

function readOcclusion(input, columns, instances, shapes, patterns, originX, originZ) {
    // A dense byte grid makes the inner vertex loop a handful of array lookups.
    // Bound its memory and use a sparse set for exceptionally tall or wide tiles.
    let minY = Infinity, maxY = -Infinity, width = 0, depth = 0;
    for (const {chunk, x, z, start, count} of columns) {
        check(x >= originX && z >= originZ && x - originX < 65534 && z - originZ < 65534);
        width = Math.max(width, x - originX + 3);
        depth = Math.max(depth, z - originZ + 3);
        maxY = Math.max(maxY, chunk.coords[start * 3 + 1]);
        minY = Math.min(minY, chunk.coords[(start + count - 1) * 3 + 1]);
    }
    const size = width * depth * (maxY - minY + 3);
    const dense = size > 0 && size <= 4194304 ? new Uint8Array(size) : null;
    const sparse = dense ? null : new Set();
    const offset = dense ? (x, y, z) => (y * width + x) * depth + z
        : (x, y, z) => y * 4294967296 + x * 65536 + z;
    const base = dense ? offset(1, 1 - minY, 1) : 0;
    const neighbour = bit => offset(Math.floor(bit / 9) - 1, Math.floor(bit / 3) % 3 - 1, bit % 3 - 1);
    for (const pattern of patterns) {
        if (pattern) for (const sample of pattern) sample.offset = neighbour(sample.bit);
    }
    const add = dense ? key => { dense[key] = 1; } : key => sparse.add(key);
    let edge = input.uint(instances.length) - 1, index = 0;
    for (const {chunk, x, z, count, start} of columns) {
        for (let i = start; i < start + count; i++, index++) {
            const key = base + offset(x - originX, chunk.coords[i * 3 + 1], z - originZ);
            if (shapes[instances[index]].occluding) add(key);
            if (edge !== index) continue;
            let mask = input.uint(0x7ffffff);
            while (mask) {
                add(key + neighbour(31 - Math.clz32(mask & -mask)));
                mask &= mask - 1;
            }
            const delta = input.uint(instances.length - index - 1);
            edge = delta ? index + delta : -1;
        }
    }
    return {dense, sparse, base, offset};
}

// Use normalized signed bytes and a single flat normal per triangle.
function setNormal(position, normal, p) {
    const f = Math.fround;
    const ax = f(position[p + 3] - position[p]);
    const ay = f(position[p + 4] - position[p + 1]);
    const az = f(position[p + 5] - position[p + 2]);
    const bx = f(position[p + 6] - position[p]);
    const by = f(position[p + 7] - position[p + 1]);
    const bz = f(position[p + 8] - position[p + 2]);
    const x = f(f(ay * bz) - f(az * by));
    const y = f(f(az * bx) - f(ax * bz));
    const z = f(f(ax * by) - f(ay * bx));
    const length = f(Math.sqrt(f(f(f(x * x) + f(y * y)) + f(z * z))));
    for (let i = p; i < p + 9; i += 3) {
        normal[i] = f(x / length) * 128 - 0.5;
        normal[i + 1] = f(y / length) * 128 - 0.5;
        normal[i + 2] = f(z / length) * 128 - 0.5;
    }
}

function readHeader(buffer) {
    const input = new Reader(buffer, 0);
    check(input.int() === 0x474d4301);
    const originX = input.int(), originZ = input.int();
    const total = input.uint(MAX_TRIANGLES);
    check(total <= input.view.byteLength * 2);
    const palette = [], shapes = [], required = new Map();
    for (let n = input.uint(total); n > 0; n--) {
        palette.push(utf8.decode(input.bytes(input.uint())));
    }
    const requireModel = id => {
        const page = Math.floor(id / PAGE_SIZE);
        required.set(page, Math.max(required.get(page) || 0, id % PAGE_SIZE + 1));
    };
    for (let n = input.uint(total); n > 0; n--) {
        const state = input.uint(palette.length * 2 - 1);
        const flags = input.uint();
        requireModel(flags >>> 1);
        shapes.push({state: state >>> 1, occluding: state & 1, model: flags >>> 1, paired: flags & 1, uses: 0});
    }
    const extraId = input.uint() - 1;
    if (extraId >= 0) requireModel(extraId);
    return {input, originX, originZ, total, palette, shapes, required, extraId};
}

export function decodeSurfaceTile(buffer, pages) {
    return buildGeometry(readHeader(buffer), pages);
}

function buildGeometry({input, originX, originZ, total, palette, shapes, extraId}, pages) {
    const templates = [], indices = new Map(), materials = new Map(), patterns = [];
    const resolve = face => {
        if (indices.has(face)) return indices.get(face);
        const id = face.material;
        if (!materials.has(id)) materials.set(id, {id, count: 0, cursor: 0});
        // Mutable draw cursors and sampling strides are local to this tile.
        const pattern = face.pattern?.map(sample => ({...sample}));
        if (pattern) patterns.push(pattern);
        const index = templates.length;
        templates.push({...face, pattern, material: materials.get(id)});
        indices.set(face, index);
        return index;
    };
    let budget = total;
    const model = id => {
        const faces = pages.get(Math.floor(id / PAGE_SIZE))?.[id % PAGE_SIZE];
        check(faces && faces.length <= budget);
        budget -= faces.length;
        return faces.map(resolve);
    };
    for (const shape of shapes) {
        shape.ids = model(shape.model);
        check(!shape.paired || shape.ids.length % 2 === 0);
    }
    const {chunks, columns, instances, remaining} = readBlocks(input, total, shapes);
    const extra = {ids: extraId < 0 ? [] : model(extraId), paired: false, uses: 1};
    check(extra.ids.length === remaining);
    const cells = readOcclusion(input, columns, instances, shapes, patterns, originX, originZ);

    // Count by material once per distinct model, then fill contiguous draw groups.
    let paired = 0, inferred = 0;
    for (const shape of [...shapes, extra]) {
        for (const id of shape.ids) templates[id].material.count += shape.uses * 3;
        if (shape.paired) {
            paired += shape.ids.length / 2 * shape.uses;
            for (let j = 0; j < shape.ids.length; j += 2) {
                if (templates[shape.ids[j]].pattern) inferred += shape.uses;
            }
        }
    }
    const light = input.bytes(total - paired);
    const occlusion = input.bytes(total * 3 - paired * 5 - inferred);
    const geometry = new BufferGeometry();
    geometry.userData.surface = {palette, chunks};
    let start = 0;
    for (const material of [...materials.values()].sort((a, b) => a.id - b.id)) {
        material.cursor = start;
        geometry.addGroup(start, material.count, material.id);
        start += material.count;
    }
    const position = new Float32Array(total * 9), uv = new Float32Array(total * 6);
    const normal = new Int8Array(total * 9), color = new Uint8Array(total * 9);
    const ao = new Uint8Array(total * 3);
    const sunlight = new Int8Array(total * 3), blocklight = new Int8Array(total * 3);

    let face = 0, li = 0, ai = 0;
    let nextTint = input.uint(total) - 1;
    const draw = (shape, x, y, z) => {
        const key = cells.base + cells.offset(x, y, z);
        let brightness, corners;
        for (let i = 0; i < shape.ids.length; i++, face++) {
            const template = templates[shape.ids[i]];
            const {material, random, values} = template;
            const dx = random ? plantOffset(x + originX, z + originZ, 123984) : 0;
            const dz = random ? plantOffset(x + originX, z + originZ, 345542) : 0;
            const start = material.cursor;
            material.cursor += 3;
            let rgb = template.rgb;
            if (face === nextTint) {
                rgb = input.bytes(3);
                const delta = input.uint(total - face - 1);
                nextTint = delta === 0 ? -1 : face + delta;
            }
            if (shape.paired) {
                if ((i & 1) === 0) {
                    brightness = light[li++];
                    if (template.pattern) {
                        corners = 255;
                        for (const sample of template.pattern) {
                            const id = key + sample.offset;
                            if (cells.dense ? cells.dense[id] : cells.sparse.has(id)) corners -= sample.weight;
                        }
                    } else corners = occlusion[ai++];
                }
                // Triangles ABC, ACD share four two-bit corner values.
                ao[start] = (corners & 192) + 63;
                ao[start + 1] = ((corners << ((i & 1) ? 4 : 2)) & 192) + 63;
                ao[start + 2] = ((corners << ((i & 1) ? 6 : 4)) & 192) + 63;
            } else {
                brightness = light[li++];
                ao[start] = occlusion[ai++];
                ao[start + 1] = occlusion[ai++];
                ao[start + 2] = occlusion[ai++];
            }
            for (let j = 0; j < 3; j++) {
                const v = start + j, p = v * 3;
                position[p] = x + Math.fround(values[j * 3] + dx);
                position[p + 1] = y + values[j * 3 + 1];
                position[p + 2] = z + Math.fround(values[j * 3 + 2] + dz);
                uv[v * 2] = values[9 + j * 2];
                uv[v * 2 + 1] = values[10 + j * 2];
                color[p] = rgb[0];
                color[p + 1] = rgb[1];
                color[p + 2] = rgb[2];
                sunlight[v] = brightness >>> 4;
                blocklight[v] = brightness & 15;
            }
            setNormal(position, normal, start * 3);
        }
    };
    let index = 0;
    for (const {chunk, count, start, x, z} of columns) {
        for (let b = start; b < start + count; b++) {
            draw(shapes[instances[index++]], x - originX, chunk.coords[b * 3 + 1], z - originZ);
        }
    }
    draw(extra, 0, 0, 0);
    check(input.pos === input.view.byteLength && nextTint === -1);
    geometry.setAttribute("position", new BufferAttribute(position, 3));
    geometry.setAttribute("normal", new BufferAttribute(normal, 3, true));
    geometry.setAttribute("color", new BufferAttribute(color, 3, true));
    geometry.setAttribute("uv", new BufferAttribute(uv, 2));
    geometry.setAttribute("ao", new BufferAttribute(ao, 1, true));
    geometry.setAttribute("blocklight", new BufferAttribute(blocklight, 1));
    geometry.setAttribute("sunlight", new BufferAttribute(sunlight, 1));
    return geometry;
}
