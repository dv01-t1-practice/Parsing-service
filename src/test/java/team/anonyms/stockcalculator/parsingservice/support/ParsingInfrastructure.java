package team.anonyms.stockcalculator.parsingservice.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public class ParsingInfrastructure implements QuarkusTestResourceLifecycleManager {
    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    private final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.2");
    private final AtomicBoolean firstRatesRequest = new AtomicBoolean(true);
    private HttpServer server;

    @Override
    public Map<String, String> start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/iss/", this::respond);
            server.start();
            postgres.start();
            kafka.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            return Map.ofEntries(
                    Map.entry("quarkus.datasource.jdbc.url", postgres.getJdbcUrl()),
                    Map.entry("quarkus.datasource.username", postgres.getUsername()),
                    Map.entry("quarkus.datasource.password", postgres.getPassword()),
                    Map.entry("kafka.bootstrap.servers", kafka.getBootstrapServers()),
                    Map.entry("quarkus.rest-client.moex-iss.url", url),
                    Map.entry("quarkus.rest-client.moex-passport.url", url),
                    Map.entry("quarkus.scheduler.enabled", "false"),
                    Map.entry("quarkus.http.test-port", "0"),
                    Map.entry("moex.username", ""),
                    Map.entry("moex.password", ""),
                    Map.entry("moex.iss.min-request-interval", "PT0S"),
                    Map.entry("moex.iss.max-attempts", "1")
            );
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            stop();
            throw e;
        }
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            URI uri = exchange.getRequestURI();
            String query = Objects.requireNonNullElse(uri.getQuery(), "");
            boolean ratesUnavailable = uri.getPath().contains("/indicativerates/") && firstRatesRequest.getAndSet(false);
            if (ratesUnavailable || query.contains("q=RU000A10DQA8")) {
                exchange.sendResponseHeaders(503, -1);
                return;
            }

            String name = fixture(uri.getPath(), query);
            if (name == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }

            String json = read(name);
            if (query.contains("q=US0378331005")) {
                json = json.replace("RU000A1038V6", "US0378331005").replace("SU26238RMFS4", "AAPL");
            } else if (uri.getPath().endsWith("/AAPL.json")) {
                json = json.replace("\"bonds\"", "\"shares\"");
            }
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static String fixture(String path, String query) {
        return switch (path) {
            case "/iss/securities.json" -> "search_RU000A1038V6";
            case "/iss/securities/SU26238RMFS4.json", "/iss/securities/AAPL.json" -> "security_SU26238RMFS4";
            case "/iss/engines/stock/markets/bonds/boards/TQOB/securities/SU26238RMFS4.json" -> "board_SU26238RMFS4";
            case "/iss/history/engines/stock/markets/bonds/boards/TQOB/securities/SU26238RMFS4.json" -> "history_SU26238RMFS4";
            case "/iss/securities/SU26238RMFS4/bondization.json" -> "bondization_SU26238RMFS4";
            case "/iss/statistics/engines/futures/markets/indicativerates/securities.json" -> "indicative_rates";
            case "/iss/engines/currency/markets/selt/boards/CETS/securities.json" ->
                    query.contains("marketdata.columns") ? "currency_board_rates" : "currency_board_pairs";
            case "/iss/engines/currency/markets/selt/boards/CNGD/securities.json" -> "currency_negotiated_deals_rates";
            default -> null;
        };
    }

    private static String read(String name) throws IOException {
        try (InputStream stream = ParsingInfrastructure.class.getResourceAsStream("/moex/" + name + ".json")) {
            if (stream == null) {
                throw new IOException("Missing MOEX fixture " + name);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Override
    public void stop() {
        if (server != null) {
            server.stop(0);
        }
        try {
            kafka.stop();
        } finally {
            postgres.stop();
        }
    }
}
