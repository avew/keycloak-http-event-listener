# keycloak-event-listener-http

A Keycloak event listener provider (`http`) that POSTs every user event and admin event of a
realm as JSON to an HTTP endpoint, for example the audit service of this platform.

Originally an adaptation of mhuin's `keycloak-event-listener-mqtt`. Built and tested against
Keycloak **26.8.4**; the same jar also runs on 25.0.6.

## Build

Java 17 or newer and Maven.

```
mvn clean package
```

Deploy `target/event-listener-http-jar-with-dependencies.jar`. The Keycloak jars are `provided`
and must stay that way: a provider jar that carries copies of `keycloak-core` or
`keycloak-common` stops the server at startup (`IllegalAccessError` or
`loader constraint violation`), whatever their version.

To build against another Keycloak release: `mvn clean package -Dversion.keycloak=26.8.3`.

## Deploy

1. Copy the jar to `{KEYCLOAK_HOME}/providers/` (in a container image: before `kc.sh build`).
2. Run `kc.sh build` for an optimized image, or let `start`/`start-dev` build on startup.
3. In the Admin Console, enable the listener for the realm:
   *Realm settings* → *Events* → *Event listeners* → add `http`. Saving the events configuration
   fails with `Unknown event listener` while the jar is missing.

## Configuration

Options are SPI options of the provider `http` in the SPI `events-listener`. Both formats work on
Keycloak 26.8.4:

```
--spi-events-listener--http--server-uri=http://audit-svc:9101/webhook      # Keycloak 26.3+
--spi-events-listener-http-server-uri=http://audit-svc:9101/webhook        # older format
```

As environment variables: `KC_SPI_EVENTS_LISTENER__HTTP__SERVER_URI`.

| Option | Default | Meaning |
| --- | --- | --- |
| `server-uri` | `http://localhost:9191/svc/audit/webhook` | Endpoint that receives the JSON `POST` |
| `api-key` | none | Sent as header `X-API-KEY` on every request when set |
| `exclude-events` | none | Comma-separated user event types that are not sent, e.g. `CODE_TO_TOKEN,REFRESH_TOKEN`. Names Keycloak no longer knows are skipped with a warning instead of stopping the server |
| `excludes-operations` | none | Comma-separated admin operation types (`CREATE`, `UPDATE`, `DELETE`, `ACTION`) that are not sent. Admin events are only produced when the realm has *Admin events* enabled |

The request is sent synchronously from the thread that produced the event, with OkHttp's default
timeouts (10 seconds each for connect, read and write). A slow endpoint therefore slows the
login that triggered the event, and a failed request is logged and dropped, not retried.

## Payload

User event (`LOGIN`), as produced by Keycloak 26.8.4:

```json
{
  "id": "...",
  "time": 1766400000000,
  "type": "LOGIN",
  "realmId": "...",
  "realmName": "myrealm",
  "clientId": "my-client",
  "userId": "...",
  "sessionId": "...",
  "ipAddress": "10.0.0.1",
  "details": {
    "auth_method": "openid-connect",
    "auth_type": "code",
    "redirect_uri": "https://app.example/callback",
    "consent": "no_consent_required",
    "code_id": "...",
    "username": "jdoe"
  }
}
```

Admin event (`CREATE` of a user):

```json
{
  "id": "...",
  "time": 1766400000000,
  "realmId": "...",
  "realmName": "myrealm",
  "authDetails": { "realmId": "...", "realmName": "master", "clientId": "...", "userId": "...", "ipAddress": "10.0.0.1" },
  "resourceType": "USER",
  "operationType": "CREATE",
  "resourcePath": "users/...",
  "representation": "{...}"
}
```

Admin events have no `type` field; consumers that switch on `type` must handle that. Newer
Keycloak releases add fields and details (26.8.4 adds `refresh_token_provider_id` to `LOGIN`
details) and new event types (`UPDATE_CREDENTIAL`, `REMOVE_CREDENTIAL` since 26.0, next to the
deprecated `UPDATE_PASSWORD`), so consumers should ignore what they do not know.

## Logging

The provider logs through JBoss Logging under `io.github.avew.keycloak.providers.events.http`.
Failed requests are logged at `WARN` with the HTTP status; request and response bodies only at
`DEBUG`.

## Tests

```
mvn test
```

The tests start a local HTTP server (OkHttp `MockWebServer`) in place of the webhook; no Keycloak
server is needed.
