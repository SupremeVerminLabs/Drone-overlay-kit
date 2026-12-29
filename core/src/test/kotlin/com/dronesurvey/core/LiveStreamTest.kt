package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LiveStreamTest {
    @Test fun onlyRtmpAddressesWithAServer() {
        assertNull(LiveStream.problem("rtmp://a.rtmp.youtube.com/live2/abcd-efgh-1234"))
        assertNull(LiveStream.problem(" rtmps://live-api-s.facebook.com:443/rtmp/FB-1 "))
        assertNotNull(LiveStream.problem(""))
        assertNotNull(LiveStream.problem("https://youtube.com/live"))
        assertNotNull(LiveStream.problem("rtmp:///live/key"))
        assertNotNull(LiveStream.problem("rtmp://host/live/a key"))
    }

    @Test fun theStreamKeyIsHidden() {
        assertEquals("rtmp://a.rtmp.youtube.com/live2/••••1234", LiveStream.shown("rtmp://a.rtmp.youtube.com/live2/abcd-efgh-1234"))
        assertEquals("rtmp://host/live/••••", LiveStream.shown("rtmp://host/live/abc"))
        assertEquals("rtmp://host", LiveStream.shown("rtmp://host"))
    }

    @Test fun panelLine() {
        assertEquals("Live to rtmp://h/••••1234 · 2048 kbps · 30 fps", LiveStream.line(LiveStreamState(true, "rtmp://h/••••1234", 2048.4, 30.0)))
        assertEquals("Not streaming. The server refused it.", LiveStream.line(LiveStreamState(problem = "The server refused it.")))
    }
}
