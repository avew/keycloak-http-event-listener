/*
 * Copyright 2019 Red Hat, Inc. and/or its affiliates
 * and other contributors as indicated by the @author tags.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.avew.keycloak.providers.events.http;

import com.google.gson.Gson;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.jboss.logging.Logger;
import org.keycloak.events.Event;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventType;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.OperationType;

import java.io.IOException;
import java.util.Set;

/**
 * Posts each event as JSON to the configured endpoint, from the thread that produced the event.
 * A failed request is logged and dropped: the login or admin action that produced the event must
 * not fail because the webhook is down.
 *
 * @author <a href="mailto:jessy.lenne@stadline.com">Jessy Lenne</a>
 */
public class HTTPEventListenerProvider implements EventListenerProvider {

    static final String API_KEY_HEADER = "X-API-KEY";

    private static final Logger LOG = Logger.getLogger(HTTPEventListenerProvider.class);
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final Gson GSON = new Gson();

    private final OkHttpClient httpClient;
    private final Set<EventType> excludedEvents;
    private final Set<OperationType> excludedAdminOperations;
    private final String serverUri;
    private final String apiKey;

    HTTPEventListenerProvider(OkHttpClient httpClient, Set<EventType> excludedEvents,
                              Set<OperationType> excludedAdminOperations, String serverUri, String apiKey) {
        this.httpClient = httpClient;
        this.excludedEvents = excludedEvents;
        this.excludedAdminOperations = excludedAdminOperations;
        this.serverUri = serverUri;
        this.apiKey = apiKey;
    }

    @Override
    public void onEvent(Event event) {
        if (excludedEvents.contains(event.getType())) {
            return;
        }
        post(GSON.toJson(event), event.getType() + " event");
    }

    @Override
    public void onEvent(AdminEvent event, boolean includeRepresentation) {
        if (excludedAdminOperations.contains(event.getOperationType())) {
            return;
        }
        post(GSON.toJson(event), event.getOperationType() + " admin event");
    }

    private void post(String json, String what) {
        Request.Builder request = new Request.Builder().url(serverUri).post(RequestBody.create(json, JSON));
        if (apiKey != null) {
            request.header(API_KEY_HEADER, apiKey);
        }
        LOG.debugf("Posting %s to %s: %s", what, serverUri, json);
        try (Response response = httpClient.newCall(request.build()).execute()) {
            String body = response.body() == null ? "" : response.body().string();
            if (response.isSuccessful()) {
                LOG.debugf("%s accepted by %s: %d %s", what, serverUri, response.code(), body);
            } else {
                LOG.warnf("%s rejected by %s: %d %s", what, serverUri, response.code(), body);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warnf("%s not delivered to %s: %s", what, serverUri, e.toString());
            LOG.debug("Delivery failure", e);
        }
    }

    @Override
    public void close() {
    }

}
