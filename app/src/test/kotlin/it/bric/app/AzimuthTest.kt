package it.bric.app

import android.view.Surface
import org.junit.Assert.*
import org.junit.Test

class AzimuthTest {
    @Test fun `bussola con telefono orizzontale, verticale e di lato`() {
        // righe: est, nord, alto; colonne: assi del telefono
        val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f); assertEquals(0f, azimuth(flat, Surface.ROTATION_0), .1f)
        val flatEast = floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f); assertEquals(90f, azimuth(flatEast, Surface.ROTATION_0), .1f)
        // in piedi, schermo verso chi guarda a nord: lo schermo è rivolto a sud
        val up = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f); assertEquals(0f, azimuth(up, Surface.ROTATION_0), .1f)
        // girato a sinistra: il lato destro sta in alto
        assertEquals(90f, azimuth(flat, Surface.ROTATION_90), .1f); assertEquals(270f, azimuth(flat, Surface.ROTATION_270), .1f)
        assertEquals(20f, turnBetween(350f, 10f), .01f); assertEquals(-20f, turnBetween(10f, 350f), .01f)
    }
}
