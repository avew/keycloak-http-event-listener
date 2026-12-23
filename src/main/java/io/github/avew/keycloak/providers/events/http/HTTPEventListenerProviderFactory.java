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

import okhttp3.OkHttpClient;
import org.jboss.logging.Logger;
import org.keycloak.Config;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.events.EventType;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;

/**
 * Builds the {@code http} event listener from its SPI options: {@code serverUri}, {@code apiKey},
 * {@code exclude-events} and {@code excludesOperations}. On the command line they are
 * {@code --spi-events-listener--http--server-uri}, {@code --api-key}, {@code --exclude-events}
 * and {@code --excludes-operations}. One HTTP client is shared by every provider instance.
 *
 * @author <a href="mailto:jessy.lenne@stadline.com">Jessy Lenne</a>
 */
public class HTTPEventListenerProviderFactory implements EventListenerProviderFactory {

    public static final String ID = "http";
    static final String DEFAULT_SERVER_URI = "http://localhost:9191/svc/audit/webhook";

    private static final Logger LOG = Logger.getLogger(HTTPEventListenerProviderFactory.class);

    private Set<EventType> excludedEvents = Collections.emptySet();
    private Set<OperationType> excludedAdminOperations = Collections.emptySet();
    private String serverUri = DEFAULT_SERVER_URI;
    private String apiKey;
    private OkHttpClient httpClient;

    @Override
    public EventListenerProvider create(KeycloakSession session) {
        return new HTTPEventListenerProvider(httpClient, excludedEvents, excludedAdminOperations, serverUri, apiKey);
    }

    @Override
    public void init(Config.Scope config) {
        excludedEvents = known(config.getArray("exclude-events"), EventType::valueOf, "exclude-events");
        excludedAdminOperations = known(config.getArray("excludesOperations"), OperationType::valueOf, "excludesOperations");
        serverUri = config.get("serverUri", DEFAULT_SERVER_URI);
        apiKey = config.get("apiKey");
        httpClient = new OkHttpClient();
        LOG.infof("http event listener posts to %s (%d excluded event types, %d excluded admin operations, api key %s)",
                serverUri, excludedEvents.size(), excludedAdminOperations.size(), apiKey == null ? "not set" : "set");
    }

    /**
     * Keycloak removes event types over time (UPDATE_PASSWORD is deprecated since 26.0). A name the
     * running server no longer knows is skipped with a warning; it must not keep the server from
     * starting.
     */
    private static <T extends Enum<T>> Set<T> known(String[] names, Function<String, T> valueOf, String option) {
        if (names == null) {
            return Collections.emptySet();
        }
        Set<T> values = new LinkedHashSet<>();
        for (String name : names) {
            try {
                values.add(valueOf.apply(name));
            } catch (IllegalArgumentException e) {
                LOG.warnf("Option %s names '%s', which this Keycloak does not know; ignored", option, name);
            }
        }
        return Collections.unmodifiableSet(values);
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {
    }

    @Override
    public void close() {
        if (httpClient == null) {
            return;
        }
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
        httpClient = null;
    }

    @Override
    public String getId() {
        return ID;
    }

}
