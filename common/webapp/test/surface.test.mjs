import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {gunzipSync} from "node:zlib";
import {test} from "node:test";
import {PRBMLoader} from "./PRBMLoader.mjs";
import {decodeSurfaceModels, decodeSurfaceTile} from "../src/js/map/hires/SurfaceTile.js";

const loader = new PRBMLoader();
const fixture = process.argv[2] || new URL("../../../core/build/surface-test/tile", import.meta.url).href;
const read = ext => {
    const path = fixture + ext;
    return new Uint8Array(readFileSync(path.startsWith("file:") ? new URL(path) : path)).buffer;
};

test("GMC reconstructs every original BlueMap vertex attribute and draw group", () => {
    const expected = loader.parse(read(".prbm"));
    const models = decodeSurfaceModels(new Uint8Array(gunzipSync(read(".gmm"))).buffer);
    const pages = new Map([[0, models]]);
    assert.throws(() => decodeSurfaceTile(read(".gmc"), new Map()));
    const actual = decodeSurfaceTile(read(".gmc"), pages);
    assert.deepEqual(actual.groups, expected.groups);
    assert.deepEqual(Object.keys(actual.attributes), Object.keys(expected.attributes));
    for (const [name, attribute] of Object.entries(expected.attributes)) {
        const other = actual.attributes[name];
        assert.equal(other.itemSize, attribute.itemSize);
        assert.equal(other.normalized, attribute.normalized);
        assert.deepEqual(other.array, attribute.array, name);
    }
    if (!process.argv[2]) {
        const {chunks, palette} = actual.userData.surface;
        assert.deepEqual(palette, ["minecraft:grass_block[snowy=false]"]);
        assert.deepEqual([...chunks[0].coords], [-30, 320, 2, -30, -64, 2]);
        assert.deepEqual([...chunks[1].coords], [1, -64, 33]);
        assert.equal(chunks[0].nbt.get(0)[0], 10);
    }
});

test("rejects truncated, oversized or unsupported tiles", () => {
    const input = read(".gmc");
    const raw = new Uint8Array(gunzipSync(read(".gmm"))).buffer;
    const pages = new Map([[0, decodeSurfaceModels(raw)]]);
    assert.throws(() => decodeSurfaceModels(raw.slice(0, -1)));
    assert.throws(() => decodeSurfaceTile(input.slice(0, -1), pages));
    const view = new DataView(input);
    view.setUint32(12, 0xffffffff);
    assert.throws(() => decodeSurfaceTile(input, pages));
    view.setUint8(3, 2);
    assert.throws(() => decodeSurfaceTile(input, pages));
});
