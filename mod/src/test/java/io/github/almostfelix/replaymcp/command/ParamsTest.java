package io.github.almostfelix.replaymcp.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class ParamsTest {

    private static Params params(String json) throws RpcException {
        return Params.of(JsonParser.parseString(json));
    }

    private static void assertInvalid(String message, Executable call) {
        RpcException e = assertThrows(RpcException.class, call);
        assertEquals(ErrorKind.INVALID_ARGUMENT, e.kind());
        assertEquals(-32602, e.code());
        assertEquals(message, e.getMessage());
    }

    @Test
    void missingNullAndEmptyParamsAreEquivalent() throws RpcException {
        for (Params p : new Params[] {Params.of(null), Params.of(JsonNull.INSTANCE), params("{}")}) {
            assertFalse(p.has("anything"));
            assertEquals(128.0, p.optDouble("radius", 128));
            assertEquals(50, p.optInt("limit", 50));
            assertNull(p.optObject("at"));
        }
    }

    @Test
    void rejectsNonObjectParams() {
        assertInvalid("params must be an object", () -> Params.of(new JsonArray()));
    }

    @Test
    void jsonNullFieldsCountAsAbsent() throws RpcException {
        Params p = params("{\"spectating\":null}");
        assertFalse(p.has("spectating"));
        assertNull(p.optNullableInt("spectating"));
    }

    @Test
    void readsTypedValues() throws RpcException {
        Params p = params("{\"s\":\"x\",\"d\":1.5,\"i\":3,\"big\":100000,\"b\":true,\"a\":[1],\"o\":{\"k\":2}}");
        assertEquals("x", p.requireString("s"));
        assertEquals(1.5, p.requireDouble("d"));
        assertEquals(3, p.requireInt("i"));
        assertEquals(100000.0, p.optDouble("big", 128));
        assertTrue(p.optBoolean("b", false));
        assertEquals(1, p.requireArray("a").size());
        assertEquals(2, p.requireObject("o").requireInt("k"));
    }

    @Test
    void integersMayBeWrittenAsWholeDoubles() throws RpcException {
        assertEquals(2000, params("{\"replayMs\":2000.0}").requireInt("replayMs"));
    }

    @Test
    void errorsNameTheField() throws RpcException {
        Params p = params("{\"s\":1,\"i\":1.5,\"n\":\"x\",\"b\":1,\"long\":3000000000,\"at\":{\"pose\":{\"x\":\"1\"}}}");
        assertInvalid("s must be a string", () -> p.requireString("s"));
        assertInvalid("i must be an integer", () -> p.requireInt("i"));
        assertInvalid("n must be a number", () -> p.requireDouble("n"));
        assertInvalid("b must be a boolean", () -> p.optBoolean("b", false));
        assertInvalid("long is out of range", () -> p.requireInt("long"));
        assertInvalid("missing is required", () -> p.requireString("missing"));
        assertInvalid("at.pose.x must be a number",
                () -> p.requireObject("at").requireObject("pose").requireDouble("x"));
    }

    @Test
    void choicesAreCaseInsensitive() throws RpcException {
        assertEquals("png", params("{\"format\":\"PNG\"}").optChoice("format", "jpeg", "jpeg", "png"));
        assertEquals("jpeg", params("{}").optChoice("format", "jpeg", "jpeg", "png"));
        assertInvalid("format must be one of jpeg, png",
                () -> params("{\"format\":\"gif\"}").optChoice("format", "jpeg", "jpeg", "png"));
    }
}
