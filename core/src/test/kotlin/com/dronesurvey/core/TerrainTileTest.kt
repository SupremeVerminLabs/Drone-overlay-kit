package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainTileTest {
    @Test fun decodesTerrariumColours() {
        assertEquals(0.0, Terrarium.decode(128, 0, 0), 1e-9)
        assertEquals(100.5, Terrarium.decode(128, 100, 128), 1e-9)
        assertEquals(-32512.0, Terrarium.decode(1, 0, 0), 1e-9)
        assertEquals(100.0f, Terrarium.decodeArgb(0xFF806400.toInt()), 1e-6f)
        assertTrue(Terrarium.decodeArgb(0x00806400).isNaN())
        // far outside anything on Earth: a broken tile, not ground
        assertTrue(Terrarium.decodeArgb(0xFF000000.toInt()).isNaN())
    }

    @Test fun tileCoordinates() {
        val (x, y) = Terrarium.tileXY(LatLon(0.0, 0.0), 13)
        assertEquals(4096.0, x, 1e-9); assertEquals(4096.0, y, 1e-9)
        val p = LatLon(38.9, -120.84)
        val id = Terrarium.tileOf(p)
        assertEquals(13, id.z)
        val nw = Terrarium.corner(id)
        assertTrue(nw.lat >= p.lat && nw.lon <= p.lon)
        assertEquals("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/13/${id.x}/${id.y}.png", id.url)
        val around = Terrarium.tilesAround(p, 2200.0)
        assertEquals(id, around.first())
        assertTrue(around.size in 4..16)
    }

    @Test fun samplesBetweenPixelCentres() {
        val id = TileId(13, 1340, 3140)
        val tile = HeightTile(id, 2, floatArrayOf(0f, 10f, 20f, 30f))
        // the tile's middle is the corner of the zoom-14 tile one step in
        val mid = Terrarium.corner(TileId(14, 2 * id.x + 1, 2 * id.y + 1))
        assertEquals(15.0, tile.heightAt(mid)!!, 1e-6)
        // outside the tile
        assertNull(tile.heightAt(Terrarium.corner(TileId(13, id.x + 3, id.y + 3))))
        // next to missing data: no guess
        val holey = HeightTile(id, 2, floatArrayOf(0f, Float.NaN, 20f, 30f))
        assertNull(holey.heightAt(mid))
    }
}
