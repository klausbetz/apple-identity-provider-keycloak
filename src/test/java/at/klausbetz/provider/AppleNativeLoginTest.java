package at.klausbetz.provider;

import org.junit.jupiter.api.Test;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.representations.JsonWebToken;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppleNativeLoginTest {

    @Test
    void nativeLoginRequiresAnExplicitClientId() {
        AppleIdentityProviderConfig config = new AppleIdentityProviderConfig();

        assertNull(config.getNativeClientId());
        config.getConfig().put(AppleIdentityProviderConfig.NATIVE_CLIENT_ID, "  ");
        assertNull(config.getNativeClientId());
        config.getConfig().put(AppleIdentityProviderConfig.NATIVE_CLIENT_ID, " com.example.hybrid ");
        assertEquals("com.example.hybrid", config.getNativeClientId());
    }

    @Test
    void acceptsOnlyTheNonceFromTheCurrentBrowserTransaction() {
        JsonWebToken token = new JsonWebToken();

        assertFalse(AppleNativeLoginChallenge.matchesNonce("expected", token));
        token.setOtherClaims(OIDCLoginProtocol.NONCE_PARAM, "another-transaction");
        assertFalse(AppleNativeLoginChallenge.matchesNonce("expected", token));
        token.setOtherClaims(OIDCLoginProtocol.NONCE_PARAM, "expected");
        assertTrue(AppleNativeLoginChallenge.matchesNonce("expected", token));
        assertFalse(AppleNativeLoginChallenge.matchesNonce(null, token));
    }
}
