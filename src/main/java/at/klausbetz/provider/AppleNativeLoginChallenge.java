package at.klausbetz.provider;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.representations.JsonWebToken;

public record AppleNativeLoginChallenge(
        String state,
        String nonce,
        @JsonProperty("callback_url") String callbackUrl
) {
    static boolean matchesNonce(String expected, JsonWebToken token) {
        return expected != null && expected.equals(token.getOtherClaims().get(OIDCLoginProtocol.NONCE_PARAM));
    }
}
