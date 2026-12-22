package io.github.almostfelix.replaymcp.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TokensTest {

    @Test
    void generatesDistinct64CharacterHexTokens() {
        String a = Tokens.generate();
        assertTrue(a.matches("[0-9a-f]{64}"), a);
        assertNotEquals(a, Tokens.generate());
    }

    @Test
    void matchesOnlyTheExactBearerToken() {
        String token = Tokens.generate();
        assertTrue(Tokens.matchesBearer("Bearer " + token, token));
        assertTrue(Tokens.matchesBearer("bearer " + token + " ", token));
        assertFalse(Tokens.matchesBearer(null, token));
        assertFalse(Tokens.matchesBearer(token, token));
        assertFalse(Tokens.matchesBearer("Basic " + token, token));
        assertFalse(Tokens.matchesBearer("Bearer " + token.substring(1), token));
        assertFalse(Tokens.matchesBearer("Bearer", token));
    }
}
