package com.libo.inventory.aggregation.kafka.event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AdjustmentApprovedEventTest {
    @Autowired ObjectMapper mapper;

    private ObjectNode fixture() throws IOException {
        var resource = new ClassPathResource("kafka/adjustment-approved-v1.json");
        return (ObjectNode) mapper.readTree(resource.getContentAsByteArray());
    }

    @Test
    void readsApprovalPayloadWithAdditiveFields() throws IOException {
        var json = fixture();
        json.put("source", "approval");
        ((ObjectNode) json.get("data")).put("extra", true);
        var event = AdjustmentApprovedEvent.read(mapper, json.toString());
        assertEquals(UUID.fromString("d13b730b-9c41-47a4-837b-1154d04ad122"), event.eventId());
        assertEquals(Instant.parse("2026-12-12T10:00:45.123456Z"), event.occurredAt());
        assertEquals(UUID.fromString("f522217a-6ac9-41d9-a80d-89818ffcb660"), event.data().operationId());
        assertEquals(1, event.eventVersion());
        assertEquals("包装破损", event.data().description());
        assertEquals(5, event.data().quantity());
        assertEquals(0L, event.data().approvalVersion());
    }

    @Test
    void readsV2WithoutTypeAndIgnoresLegacyType() throws IOException {
        var json = fixture();
        var data = (ObjectNode) json.get("data");
        data.put("requestType", "UNKNOWN");
        var legacy = AdjustmentApprovedEvent.read(mapper, json.toString());
        data.remove("requestType");
        json.put("eventVersion", 2);
        var current = AdjustmentApprovedEvent.read(mapper, json.toString());
        assertEquals(2, current.eventVersion());
        assertEquals(legacy.data(), current.data());
    }

    @ParameterizedTest
    @CsvSource({"eventVersion,3", "eventType,ADJUSTMENT_REJECTED", "eventId,missing",
            "occurredAt,2026-12-12T10:00:00Z", "data.status,REJECTED",
            "data.quantity,0", "data.productId,-1", "data.approvalVersion,missing",
            "data.approvalVersion,-1", "data.operationId,missing", "data.description,missing"})
    void rejectsInvalidPayload(String path, String value) throws IOException {
        var json = fixture();
        ObjectNode target = path.startsWith("data.") ? (ObjectNode) json.get("data") : json;
        String field = path.substring(path.lastIndexOf('.') + 1);
        if ("missing".equals(value)) target.remove(field);
        else if (value.matches("-?[0-9]+")) target.put(field, Integer.parseInt(value));
        else target.put(field, value);
        var expected = switch (path) {
            case "eventVersion", "eventType", "occurredAt" -> IllegalArgumentException.class;
            default -> JacksonException.class;
        };
        assertThrows(expected, () -> AdjustmentApprovedEvent.read(mapper, json.toString()));
    }
}
