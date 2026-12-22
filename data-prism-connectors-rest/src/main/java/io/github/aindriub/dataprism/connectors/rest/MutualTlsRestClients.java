package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

/**
 * Builds a {@link RestClient} whose outbound connections present a client
 * certificate and trust only the anchors named in {@link TlsSettings}.
 *
 * <p>There is deliberately no fallback to the platform's default trust store or
 * an unauthenticated client: a store that cannot be opened, or a password that
 * does not match it, is a startup failure. Nothing is returned in that case, so
 * a source can never be reached over a connection this factory could not fully
 * verify.
 */
public final class MutualTlsRestClients {

    private MutualTlsRestClients() {
    }

    public static RestClient build(TlsSettings settings) {
        SSLContext sslContext = sslContext(settings);
        HttpClient httpClient = HttpClient.newBuilder()
                .sslContext(sslContext)
                .build();
        return RestClient.builder()
                .requestFactory(new JdkClientHttpRequestFactory(httpClient))
                .build();
    }

    private static SSLContext sslContext(TlsSettings settings) {
        char[] keyStorePassword = settings.keyStorePassword();
        char[] trustStorePassword = settings.trustStorePassword();
        String failing = "tls.store-type";
        try {
            KeyStore.getInstance(settings.storeType());
            failing = "tls.key-store";
            KeyStore keyStore = loadStore(settings.keyStore(), settings.storeType(), keyStorePassword);
            KeyManagerFactory keyManagerFactory =
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagerFactory.init(keyStore, keyStorePassword);

            failing = "tls.trust-store";
            KeyStore trustStore = loadStore(settings.trustStore(), settings.storeType(), trustStorePassword);
            TrustManagerFactory trustManagerFactory =
                    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagerFactory.init(trustStore);

            failing = "tls";
            SSLContext context = SSLContext.getInstance("TLSv1.3");
            context.init(keyManagerFactory.getKeyManagers(), trustManagerFactory.getTrustManagers(), null);
            return context;
        } catch (UncheckedIOException e) {
            throw unusable(failing, failing + " could not be loaded: the file cannot be read");
        } catch (GeneralSecurityException | IOException e) {
            if (failing.endsWith("-store")) {
                throw unusable(failing,
                        failing + " could not be loaded: the password or store-type is wrong or the store is damaged");
            }
            throw unusable(failing,
                    "mTLS material could not be loaded from the configured key store and trust store");
        } finally {
            Arrays.fill(keyStorePassword, '\0');
            Arrays.fill(trustStorePassword, '\0');
        }
    }

    /** No path and no cause: either can name where the key material lives. */
    private static StartupRefusalException unusable(String where, String detail) {
        return new StartupRefusalException(ConfiguredJsonSources.TLS_UNUSABLE, where, detail);
    }

    /** Throws {@link UncheckedIOException} only if the file cannot be read, never for its content or password. */
    private static KeyStore loadStore(Path path, String type, char[] password)
            throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(type);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        store.load(new ByteArrayInputStream(bytes), password);
        return store;
    }
}
