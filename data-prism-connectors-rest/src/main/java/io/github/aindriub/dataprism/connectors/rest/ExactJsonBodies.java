package io.github.aindriub.dataprism.connectors.rest;

import org.springframework.core.ResolvableType;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

/**
 * Makes a client read an {@link ObjectNode} body with every number exact.
 *
 * <p>Read as a double, two numbers a source sent as different can arrive equal. The client passed in is not
 * changed. Its copy gets, ahead of each of its JSON converters, one that reads only {@code ObjectNode}, with that
 * converter's own mapper settings. Every other converter and type is as before.
 */
final class ExactJsonBodies {

    private ExactJsonBodies() {
    }

    static RestClient exact(RestClient client) {
        boolean[] held = {false};
        RestClient exact = client.mutate()
                .configureMessageConverters(builder -> builder.configureMessageConvertersList(converters -> {
                    held[0] = !converters.isEmpty();
                    add(converters);
                }))
                .build();
        if (held[0]) {
            return exact;
        }
        // A client that names no converters uses the defaults, and naming a configurer alone turns them off.
        return client.mutate()
                .configureMessageConverters(builder -> builder.registerDefaults()
                        .configureMessageConvertersList(ExactJsonBodies::add))
                .build();
    }

    private static void add(List<HttpMessageConverter<?>> converters) {
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof JacksonJsonHttpMessageConverter json && !(json instanceof Reader)) {
                converters.add(i, reader(json));
                i++;
            }
        }
    }

    private static Reader reader(JacksonJsonHttpMessageConverter json) {
        Reader reader = new Reader(exactly(json.getMapper()));
        reader.setSupportedMediaTypes(json.getSupportedMediaTypes());
        Map<MediaType, JsonMapper> registered = json.getMappersForType(ObjectNode.class);
        if (registered != null && !registered.isEmpty()) {
            reader.registerMappersForType(ObjectNode.class,
                    mappers -> registered.forEach((type, mapper) -> mappers.put(type, exactly(mapper))));
        }
        return reader;
    }

    private static JsonMapper exactly(JsonMapper mapper) {
        return mapper.rebuild()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                // A link key is sealed from the number as it was sent.
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .build();
    }

    private static final class Reader extends JacksonJsonHttpMessageConverter {

        private Reader(JsonMapper mapper) {
            super(mapper);
        }

        @Override
        public boolean canRead(ResolvableType type, MediaType mediaType) {
            return type.resolve() == ObjectNode.class && super.canRead(type, mediaType);
        }

        @Override
        public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
            return false;
        }

        @Override
        public Object read(ResolvableType type, HttpInputMessage message, Map<String, Object> hints) {
            try {
                return super.read(type, message, hints);
            } catch (java.io.IOException | RuntimeException e) {
                // No message and no cause: either can quote the body, as a number too large to hold does.
                throw new HttpMessageNotReadableException("the response body could not be read", message);
            }
        }
    }
}
