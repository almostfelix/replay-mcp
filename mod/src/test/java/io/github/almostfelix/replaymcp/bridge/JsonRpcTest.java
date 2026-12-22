package io.github.almostfelix.replaymcp.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.almostfelix.replaymcp.command.RpcException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonRpcTest {

    @Test
    void parsesRequestWithParams() {
        JsonRpc.Request r = assertInstanceOf(JsonRpc.Request.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"time.seek\",\"params\":{\"replayMs\":5}}"));
        assertEquals(new JsonPrimitive(7), r.id());
        assertEquals("time.seek", r.method());
        assertEquals(5, r.params().getAsJsonObject().get("replayMs").getAsInt());
    }

    @Test
    void acceptsMissingNullAndEmptyParams() {
        JsonRpc.Request missing = assertInstanceOf(JsonRpc.Request.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"status\"}"));
        assertNull(missing.params());
        JsonRpc.Request nul = assertInstanceOf(JsonRpc.Request.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"status\",\"params\":null}"));
        assertTrue(nul.params().isJsonNull());
        JsonRpc.Request empty = assertInstanceOf(JsonRpc.Request.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"status\",\"params\":{}}"));
        assertEquals(new JsonObject(), empty.params());
    }

    @Test
    void notificationHasNullId() {
        JsonRpc.Request r = assertInstanceOf(JsonRpc.Request.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"method\":\"status\"}"));
        assertEquals(JsonNull.INSTANCE, r.id());
    }

    @Test
    void invalidJsonIsHttp400ParseError() {
        JsonRpc.Invalid invalid = assertInstanceOf(JsonRpc.Invalid.class, JsonRpc.parse("{not json"));
        assertEquals(400, invalid.httpStatus());
        assertEquals(JsonRpc.PARSE_ERROR, errorCode(invalid.response()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"status\"}]",
            "42",
            "{\"jsonrpc\":\"1.0\",\"id\":1,\"method\":\"status\"}",
            "{\"id\":1,\"method\":\"status\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":5}",
            "{\"jsonrpc\":\"2.0\",\"id\":{},\"method\":\"status\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"status\",\"params\":[1]}"
    })
    void malformedRequestsAreInvalidRequestWithHttp200(String body) {
        JsonRpc.Invalid invalid = assertInstanceOf(JsonRpc.Invalid.class, JsonRpc.parse(body));
        assertEquals(200, invalid.httpStatus());
        assertEquals(JsonRpc.INVALID_REQUEST, errorCode(invalid.response()));
        assertEquals("INVALID_ARGUMENT",
                invalid.response().getAsJsonObject("error").getAsJsonObject("data").get("kind").getAsString());
    }

    @Test
    void invalidRequestEchoesAValidId() {
        JsonRpc.Invalid invalid = assertInstanceOf(JsonRpc.Invalid.class,
                JsonRpc.parse("{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"method\":\"status\",\"params\":true}"));
        assertEquals("x", invalid.response().get("id").getAsString());
    }

    @Test
    void buildsResultAndErrorResponses() {
        JsonObject ok = JsonRpc.result(new JsonPrimitive(1), null);
        assertEquals("2.0", ok.get("jsonrpc").getAsString());
        assertTrue(ok.get("result").isJsonNull());

        JsonObject error = JsonRpc.error(new JsonPrimitive(2), RpcException.noReplay());
        JsonObject body = error.getAsJsonObject("error");
        assertEquals(-32000, body.get("code").getAsInt());
        assertEquals("NO_REPLAY", body.getAsJsonObject("data").get("kind").getAsString());
        assertEquals(2, error.get("id").getAsInt());
    }

    private static int errorCode(JsonObject response) {
        return response.getAsJsonObject("error").get("code").getAsInt();
    }
}
