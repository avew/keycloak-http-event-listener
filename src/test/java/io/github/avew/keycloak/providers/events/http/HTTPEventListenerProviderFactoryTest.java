package io.github.avew.keycloak.providers.events.http;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.Config;
import org.keycloak.events.Event;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventType;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.OperationType;
import org.keycloak.events.admin.ResourceType;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The provider as Keycloak would build it: configured through a {@link Config.Scope}, then handed
 * events. A local HTTP server stands in for the webhook.
 */
class HTTPEventListenerProviderFactoryTest {

    /**
     * {@link Config.SystemPropertiesScope} reads {@code prefix + key} from the system properties.
     * The keys are the ones the factory asks the scope for; on the Keycloak command line they
     * appear in dash-case ({@code --spi-events-listener--http--server-uri}).
     */
    private static final String PREFIX = "test.http-event-listener.";
    private static final List<String> OPTIONS = List.of("serverUri", "apiKey", "exclude-events", "excludesOperations");

    private final HTTPEventListenerProviderFactory factory = new HTTPEventListenerProviderFactory();
    private MockWebServer webhook;

    @BeforeEach
    void startWebhook() throws IOException {
        webhook = new MockWebServer();
        webhook.start();
        option("serverUri", webhook.url("/webhook").toString());
    }

    @AfterEach
    void stopWebhook() throws IOException {
        factory.close();
        webhook.shutdown();
        OPTIONS.forEach(name -> System.clearProperty(PREFIX + name));
    }

    @Test
    void forwardsUserEventsAsJson() throws Exception {
        webhook.enqueue(new MockResponse());
        EventListenerProvider provider = provider();

        provider.onEvent(userEvent(EventType.LOGIN));

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("POST", request.getMethod());
        assertEquals("/webhook", request.getPath());
        assertTrue(request.getHeader("Content-Type").startsWith("application/json"));
        String body = request.getBody().readUtf8();
        assertTrue(body.contains("\"type\":\"LOGIN\""), body);
        assertTrue(body.contains("\"username\":\"probe-user\""), body);
    }

    @Test
    void forwardsAdminEventsAsJson() throws Exception {
        webhook.enqueue(new MockResponse());
        EventListenerProvider provider = provider();

        provider.onEvent(adminEvent(OperationType.CREATE), false);

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        String body = request.getBody().readUtf8();
        assertTrue(body.contains("\"operationType\":\"CREATE\""), body);
        assertTrue(body.contains("\"resourcePath\":\"users/u-1\""), body);
    }

    @Test
    void sendsTheApiKeyHeaderWhenConfigured() throws Exception {
        option("apiKey", "not-a-real-key");
        webhook.enqueue(new MockResponse());

        provider().onEvent(userEvent(EventType.LOGIN));

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("not-a-real-key", request.getHeader("X-API-KEY"));
    }

    @Test
    void sendsNoApiKeyHeaderWhenNoneIsConfigured() throws Exception {
        webhook.enqueue(new MockResponse());

        provider().onEvent(userEvent(EventType.LOGIN));

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertNull(request.getHeader("X-API-KEY"));
    }

    @Test
    void excludedUserEventsAreNotSent() throws Exception {
        option("exclude-events", "LOGIN,CODE_TO_TOKEN");
        webhook.enqueue(new MockResponse());
        EventListenerProvider provider = provider();

        provider.onEvent(userEvent(EventType.LOGIN));
        provider.onEvent(userEvent(EventType.LOGOUT));

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertTrue(request.getBody().readUtf8().contains("\"type\":\"LOGOUT\""));
        assertEquals(1, webhook.getRequestCount());
    }

    /**
     * Keycloak removes event types over time (UPDATE_PASSWORD is deprecated since 26.0). A name
     * the running server no longer knows must not keep the server from starting.
     */
    @Test
    void excludedEventNamesTheServerDoesNotKnowAreSkipped() throws Exception {
        option("exclude-events", "LOGIN,NOT_AN_EVENT_TYPE");
        webhook.enqueue(new MockResponse());

        EventListenerProvider provider = assertDoesNotThrow(this::provider);
        provider.onEvent(userEvent(EventType.LOGIN));
        provider.onEvent(userEvent(EventType.LOGOUT));

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertTrue(request.getBody().readUtf8().contains("\"type\":\"LOGOUT\""));
        assertEquals(1, webhook.getRequestCount());
    }

    @Test
    void excludedAdminOperationsAreNotSentAndUnknownNamesAreSkipped() throws Exception {
        option("excludesOperations", "DELETE,NOT_AN_OPERATION");
        webhook.enqueue(new MockResponse());

        EventListenerProvider provider = assertDoesNotThrow(this::provider);
        provider.onEvent(adminEvent(OperationType.DELETE), false);
        provider.onEvent(adminEvent(OperationType.CREATE), false);

        RecordedRequest request = webhook.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertTrue(request.getBody().readUtf8().contains("\"operationType\":\"CREATE\""));
        assertEquals(1, webhook.getRequestCount());
    }

    /** A webhook outage must never fail the login that produced the event. */
    @Test
    void aFailingWebhookDoesNotBreakTheEvent() {
        webhook.enqueue(new MockResponse().setResponseCode(500));
        EventListenerProvider provider = provider();

        assertDoesNotThrow(() -> provider.onEvent(userEvent(EventType.LOGIN)));
    }

    @Test
    void anUnreachableWebhookDoesNotBreakTheEvent() throws IOException {
        EventListenerProvider provider = provider();
        webhook.shutdown();

        assertDoesNotThrow(() -> provider.onEvent(userEvent(EventType.LOGIN)));
    }

    private EventListenerProvider provider() {
        factory.init(new Config.SystemPropertiesScope(PREFIX));
        factory.postInit(null);
        return factory.create(null);
    }

    private static void option(String name, String value) {
        System.setProperty(PREFIX + name, value);
    }

    private static Event userEvent(EventType type) {
        Event event = new Event();
        event.setId("e-1");
        event.setTime(1766400000000L);
        event.setType(type);
        event.setRealmId("r-1");
        event.setRealmName("probe");
        event.setClientId("svc");
        event.setUserId("u-1");
        event.setIpAddress("10.0.0.1");
        event.setDetails(Map.of("username", "probe-user"));
        return event;
    }

    private static AdminEvent adminEvent(OperationType operation) {
        AdminEvent event = new AdminEvent();
        event.setId("a-1");
        event.setTime(1766400000000L);
        event.setRealmId("r-1");
        event.setRealmName("probe");
        event.setOperationType(operation);
        event.setResourceType(ResourceType.USER);
        event.setResourcePath("users/u-1");
        return event;
    }
}
