package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.config.ApplicationProperties;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Reviewer probes for the client ID metadata document fetcher. */
class ClientMetadataDocumentFetcherProbeTest {

    /** A server that answers headers at once, then trickles the body: the fetch must still end near the timeout. */
    @Test
    void slowBodyIsCutAtTheTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            try {
                for (int i = 0; i < 20; i++) {
                    out.write(' ');
                    out.flush();
                    Thread.sleep(500);
                }
            } catch (Exception ignored) {
                // client went away
            }
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        try {
            ApplicationProperties.Mcp.ClientMetadata properties = new ApplicationProperties.Mcp.ClientMetadata();
            properties.setAllowInsecure(true);
            properties.setTimeout(Duration.ofSeconds(1));
            ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(properties);
            long start = System.nanoTime();
            try {
                fetcher.fetch("http://127.0.0.1:" + server.getAddress().getPort() + "/client.json", "id");
            } catch (ClientMetadataDocumentFetcher.InvalidClientMetadataException e) {
                // expected
            }
            long seconds = Duration.ofNanos(System.nanoTime() - start).toSeconds();
            System.out.println("PROBE fetch with a trickled body took " + seconds + " s (timeout 1 s)");
            assertThat(seconds).isLessThan(3);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void addressClassification() throws Exception {
        String[] notPublic = {
            "127.0.0.1",
            "10.0.0.1",
            "169.254.169.254",
            "100.64.0.1",
            "::1",
            "fd00::1",
            "fe80::1",
            "::ffff:127.0.0.1",
            "::ffff:169.254.169.254",
            "0:0:0:0:0:0:7f00:1", // IPv4-compatible loopback
            "64:ff9b::a9fe:a9fe", // NAT64 of 169.254.169.254
            "2002:a9fe:a9fe::1", // 6to4 of 169.254.169.254
        };
        for (String a : notPublic) {
            InetAddress address = InetAddress.getByName(a);
            System.out.println("PROBE isPublic(" + a + " -> " + address + ") = " + ClientMetadataDocumentFetcher.isPublic(address));
        }
    }
}
