# Native Apple sign-in in a Keycloak browser login

An iOS app can use AuthenticationServices and still complete a Keycloak browser login already underway. For example, an app showing an account portal in a WebView can use the Apple sheet and return to the signed-in portal. Apps that use Keycloak access and refresh tokens directly can use the existing [token exchange flow](../README.md#token-exchange).

## Configure the provider

Set **Native Apple client ID** to your iOS bundle ID, such as `com.example.hybrid`. Leave the regular Client ID set to the Apple Services ID used by the web flow. The P8 key in **Client Secret** must be valid for the native App ID as well. Group the App ID and Services ID in Apple Developer when they represent the same app, and verify that existing users resolve to their existing linked identities.

Leaving **Native Apple client ID** empty keeps the existing web flow. Ordinary browser requests continue to use the web flow when the field is set.

## Complete the browser transaction

1. Start the normal Keycloak OIDC browser login. From its Apple broker link, send an empty POST to the same URL with `native=true` appended, preserving the original link parameters and browser cookies. Use the actual link from the login transaction. The successful response is JSON with `state`, `nonce`, and `callback_url`.
2. Pass `state` and `nonce` to `ASAuthorizationAppleIDRequest`. When Apple returns a credential, compare the returned state with the original state.
3. Use the same browser session to submit a top-level `application/x-www-form-urlencoded` POST to `callback_url` with `state` and the Apple authorization code as `code`. Keep the challenge and code out of URLs and logs. The provider validates the Apple response against the configured App ID and nonce, then resumes the Keycloak broker flow. The original relying party receives the normal OIDC response.
4. If the user cancels, restart the browser login before offering another Apple attempt, since the previous broker link has already been used.
