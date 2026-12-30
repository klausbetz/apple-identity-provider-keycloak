package at.klausbetz.provider;

import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.keycloak.OAuth2Constants;
import org.keycloak.OAuthErrorException;
import org.keycloak.authentication.authenticators.broker.AbstractIdpAuthenticator;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.UserAuthenticationIdentityProvider;
import org.keycloak.broker.provider.util.IdentityBrokerState;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.models.FederatedIdentityModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.services.ErrorPage;
import org.keycloak.services.Urls;
import org.keycloak.services.messages.Messages;
import org.keycloak.sessions.AuthenticationSessionModel;

import static at.klausbetz.provider.AppleIdentityProvider.OAUTH2_PARAMETER_CODE;

public class AppleIdentityProviderEndpoint {

    protected static final Logger logger = Logger.getLogger(AppleIdentityProviderEndpoint.class);

    private static final String OAUTH2_PARAMETER_STATE = "state";
    private static final String OAUTH2_PARAMETER_USER = "user";
    private static final String ACCESS_DENIED = "access_denied";
    private static final String USER_CANCELLED_AUTHORIZE = "user_cancelled_authorize";

    private final AppleIdentityProvider appleIdentityProvider;
    private final RealmModel realm;
    private final UserAuthenticationIdentityProvider.AuthenticationCallback callback;
    private final EventBuilder event;

    protected KeycloakSession session;

    public AppleIdentityProviderEndpoint(AppleIdentityProvider appleIdentityProvider, RealmModel realm, UserAuthenticationIdentityProvider.AuthenticationCallback callback, EventBuilder event, KeycloakSession session) {
        this.appleIdentityProvider = appleIdentityProvider;
        this.realm = realm;
        this.callback = callback;
        this.event = event;
        this.session = session;
    }

    @POST
    public Response authResponse(@FormParam(OAUTH2_PARAMETER_STATE) String state, @FormParam(OAUTH2_PARAMETER_CODE) String authorizationCode, @FormParam(OAUTH2_PARAMETER_USER) String user, @FormParam(OAuth2Constants.ERROR) String error) {
        if (state == null) {
            return errorIdentityProviderLogin(Messages.IDENTITY_PROVIDER_MISSING_STATE_ERROR);
        }

        IdentityBrokerState idpState = IdentityBrokerState.encoded(state, realm);
        String clientId = idpState.getClientId();
        String tabId = idpState.getTabId();
        if (clientId == null || tabId == null) {
            logger.errorf("Invalid state parameter: %s", state);
            return errorIdentityProviderLogin(Messages.INVALID_REQUEST, Response.Status.BAD_REQUEST);
        }

        AuthenticationSessionModel authSession = this.callback.getAndVerifyAuthenticationSession(state);
        session.getContext().setAuthenticationSession(authSession);
        var context = session.getContext();

        if (error != null) {
            logger.warn(error + " for broker login " + appleIdentityProvider.getConfig().getProviderId());
            if (error.equals(ACCESS_DENIED) || error.equals(USER_CANCELLED_AUTHORIZE)) {
                sendErrorEvent();
                return callback.cancelled(this.appleIdentityProvider.getConfig());
            } else if (error.equals(OAuthErrorException.LOGIN_REQUIRED) || error.equals(OAuthErrorException.INTERACTION_REQUIRED)) {
                return callback.error(appleIdentityProvider.getConfig(), error);
            } else {
                return callback.error(appleIdentityProvider.getConfig(), Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR);
            }
        }

        try {
            if (authorizationCode != null) {
                appleIdentityProvider.prepareClientSecret(appleIdentityProvider.getConfig().getClientId());
                BrokeredIdentityContext federatedIdentity = appleIdentityProvider.sendTokenRequest(authorizationCode, appleIdentityProvider.getConfig().getClientId(), user, authSession, Urls.identityProviderAuthnResponse(context.getUri().getBaseUri(), appleIdentityProvider.getConfig().getAlias(), context.getRealm().getName()).toString());
                if (federatedIdentity != null) {
                    clearStaleFirstBrokerLoginContext(authSession, federatedIdentity);
                    return callback.authenticated(federatedIdentity);
                }
            }
        } catch (WebApplicationException e) {
            return e.getResponse();
        } catch (Exception e) {
            logger.error("Failed to complete apple identity provider oauth callback", e);
        }
        return errorIdentityProviderLogin(Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR);
    }

    @POST
    @Path("native")
    public Response nativeResponse(@FormParam(OAUTH2_PARAMETER_STATE) String state,
                                   @FormParam(OAUTH2_PARAMETER_CODE) String authorizationCode) {
        if (appleIdentityProvider.getConfig().getNativeClientId() == null
                || state == null || state.isBlank() || authorizationCode == null || authorizationCode.isBlank()) {
            return errorIdentityProviderLogin(Messages.INVALID_REQUEST, Response.Status.BAD_REQUEST);
        }

        AuthenticationSessionModel authSession = callback.getAndVerifyAuthenticationSession(state);
        session.getContext().setAuthenticationSession(authSession);
        String nonce = authSession.getAuthNote(AppleIdentityProvider.NATIVE_LOGIN_NONCE);
        if (nonce == null) {
            return errorIdentityProviderLogin(Messages.INVALID_REQUEST, Response.Status.BAD_REQUEST);
        }
        authSession.removeAuthNote(AppleIdentityProvider.NATIVE_LOGIN_NONCE);

        try {
            BrokeredIdentityContext identity = appleIdentityProvider.redeemNativeCode(authorizationCode, authSession, nonce);
            if (identity != null) {
                clearStaleFirstBrokerLoginContext(authSession, identity);
                return callback.authenticated(identity);
            }
        } catch (WebApplicationException e) {
            return e.getResponse();
        } catch (Exception e) {
            logger.warn("Native Apple browser login could not be completed");
        }
        return errorIdentityProviderLogin(Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR);
    }

    void clearStaleFirstBrokerLoginContext(AuthenticationSessionModel authSession, BrokeredIdentityContext federatedIdentity) {
        if (authSession == null || federatedIdentity == null) {
            return;
        }

        SerializedBrokeredIdentityContext pendingContext = SerializedBrokeredIdentityContext.readFromAuthenticationSession(authSession, AbstractIdpAuthenticator.BROKERED_CONTEXT_NOTE);
        String providerAlias = appleIdentityProvider.getConfig().getAlias();
        if (pendingContext == null || !providerAlias.equals(pendingContext.getIdentityProviderId())) {
            return;
        }

        FederatedIdentityModel federatedIdentityModel = new FederatedIdentityModel(providerAlias, federatedIdentity.getId(), federatedIdentity.getUsername());
        UserModel linkedUser = session.users().getUserByFederatedIdentity(realm, federatedIdentityModel);
        if (linkedUser == null) {
            return;
        }

        logger.debugf("Apple identity '%s' is already linked to user '%s'. Removing stale first-broker-login context from authentication session.", federatedIdentity.getId(), linkedUser.getUsername());
        authSession.removeAuthNote(AbstractIdpAuthenticator.BROKERED_CONTEXT_NOTE);
        authSession.removeAuthNote(AbstractIdpAuthenticator.NESTED_FIRST_BROKER_CONTEXT);
        authSession.removeAuthNote(AbstractIdpAuthenticator.FIRST_BROKER_LOGIN_SUCCESS);
    }

    private Response errorIdentityProviderLogin(String message) {
        return errorIdentityProviderLogin(message, Response.Status.BAD_GATEWAY);
    }

    private Response errorIdentityProviderLogin(String message, Response.Status status) {
        sendErrorEvent();
        return ErrorPage.error(session, null, status, message);
    }

    private void sendErrorEvent() {
        event.event(EventType.IDENTITY_PROVIDER_LOGIN);
        event.detail("idp", appleIdentityProvider.getConfig().getProviderId());
        event.error(Errors.IDENTITY_PROVIDER_LOGIN_FAILURE);
    }
}
