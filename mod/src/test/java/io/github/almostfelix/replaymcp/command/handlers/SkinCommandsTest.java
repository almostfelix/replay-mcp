package io.github.almostfelix.replaymcp.command.handlers;

import com.google.gson.JsonParser;
import io.github.almostfelix.replaymcp.command.Params;
import io.github.almostfelix.replaymcp.command.RpcException;
import io.github.almostfelix.replaymcp.model.SkinChoice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkinCommandsTest {
    private static SkinChoice choice(String json) throws RpcException {
        return SkinCommands.choice(Params.of(JsonParser.parseString(json)));
    }

    @Test
    void readsFilesAndAccounts() throws RpcException {
        assertEquals(new SkinChoice("knight", null, null), choice("{\"skin\":\"knight\"}"));
        assertEquals(new SkinChoice(null, "jeb_", true), choice("{\"account\":\"jeb_\",\"model\":\"slim\"}"));
        assertEquals(new SkinChoice("knight", null, false), choice("{\"skin\":\"knight\",\"model\":\"wide\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"skin\":\"a\",\"account\":\"b\"}", "{\"account\":\"https://example.com\"}",
            "{\"skin\":\"a\",\"model\":\"round\"}"})
    void rejectsUnclearRequests(String json) {
        assertThrows(RpcException.class, () -> choice(json));
    }
}
