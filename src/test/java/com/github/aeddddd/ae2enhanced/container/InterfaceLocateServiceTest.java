package com.github.aeddddd.ae2enhanced.container;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 接口定位/传送请求的解析边界；非法分段必须静默拒绝，传送标志只认 "1". */
class InterfaceLocateServiceTest {

    @Test
    void parsesTeleportRequest() {
        InterfaceLocateService.Request request = InterfaceLocateService.parse("0:12:-34:56:1");

        assertNotNull(request);
        assertEquals(0, request.dimension);
        assertEquals(12, request.x);
        assertEquals(-34, request.y);
        assertEquals(56, request.z);
        assertTrue(request.teleport);
    }

    @Test
    void missingTeleportFlagMeansHighlight() {
        InterfaceLocateService.Request request = InterfaceLocateService.parse("7:1:2:3:0");
        assertNotNull(request);
        assertFalse(request.teleport);

        // 既有行为：非 "1" 的第五段按高亮处理，不视为非法请求。
        InterfaceLocateService.Request unknownFlag = InterfaceLocateService.parse("7:1:2:3:x");
        assertNotNull(unknownFlag);
        assertFalse(unknownFlag.teleport);
    }

    @Test
    void rejectsMalformedRequests() {
        assertNull(InterfaceLocateService.parse(null));
        assertNull(InterfaceLocateService.parse("7:1:2:3"));
        assertNull(InterfaceLocateService.parse("7:1:2:3:0:9"));
        assertNull(InterfaceLocateService.parse("seven:1:2:3:0"));
    }
}
