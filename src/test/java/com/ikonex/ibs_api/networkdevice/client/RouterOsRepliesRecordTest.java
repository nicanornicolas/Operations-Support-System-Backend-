package com.ikonex.ibs_api.networkdevice.client;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterOsRepliesRecordTest {

    @Test
    void interfaceRowWhoseTypeAttributeReplacedTheReplyWordIsStillARecord() {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("type", "!re");
        row.put(RouterOsReplies.REPLY_KEY, "!re");
        row.put("name", "ether1");
        row.put("type", "ether");

        assertTrue(RouterOsReplies.isRecord(row));
    }

    @Test
    void doneSentenceIsNotARecordAndOlderMapsWithoutTheMarkerStillWork() {
        assertFalse(RouterOsReplies.isRecord(Map.of("type", "!done", RouterOsReplies.REPLY_KEY, "!done")));
        assertTrue(RouterOsReplies.isRecord(Map.of("type", "!re")));
    }

    @Test
    void readsRouterOsDurations() {
        assertEquals(12, RouterOsReplies.durationMillis("12ms345us"));
        assertEquals(1020, RouterOsReplies.durationMillis("1s20ms"));
        assertEquals(1, RouterOsReplies.durationMillis("850us"));
        assertNull(RouterOsReplies.durationMillis("timeout"));
    }

    @Test
    void countsTheRowsOfAPrint() {
        java.util.List<Map<String, String>> reply = java.util.List.of(
                Map.of("type", "!re", RouterOsReplies.REPLY_KEY, "!re", ".id", "*1"),
                Map.of("type", "!re", RouterOsReplies.REPLY_KEY, "!re", ".id", "*2"),
                Map.of("type", "!done", RouterOsReplies.REPLY_KEY, "!done"));

        assertEquals(2, RouterOsReplies.rowCount(reply));
        assertEquals(0, RouterOsReplies.rowCount(java.util.List.of(Map.of("type", "!done", RouterOsReplies.REPLY_KEY, "!done"))));
    }

    @Test
    void aCountOnlyReplyIsReadFromItsRet() {
        assertEquals(35, RouterOsReplies.rowCount(java.util.List.of(
                Map.of("type", "!done", RouterOsReplies.REPLY_KEY, "!done", "ret", "35"))));
    }

    @Test
    void aRefusedPrintIsUnknownNotZero() {
        assertNull(RouterOsReplies.rowCount(java.util.List.of(
                Map.of("type", "!trap", RouterOsReplies.REPLY_KEY, "!trap", "message", "not enough permissions"),
                Map.of("type", "!done", RouterOsReplies.REPLY_KEY, "!done"))));
    }
}
