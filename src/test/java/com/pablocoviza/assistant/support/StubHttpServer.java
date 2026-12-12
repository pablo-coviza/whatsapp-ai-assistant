package com.pablocoviza.assistant.support;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Servidor HTTP local que devuelve una respuesta fija y guarda la última petición. Con route() contesta distinto
 * según el método y la ruta (sin la query), y requestLog() guarda todas las peticiones, en orden.
 */
public class StubHttpServer implements AutoCloseable {

    /** Una petición recibida: método, ruta sin la query, la query (o null), cabeceras y cuerpo. */
    public record Request(String method, String path, String query, Headers headers, String body) {

        public String header(String name) {
            return headers.getFirst(name);
        }
    }

    private record Response(int status, String body, Map<String, String> headers) {
    }

    private final HttpServer server;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<Headers> lastHeaders = new AtomicReference<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final List<Request> requestLog = new CopyOnWriteArrayList<>();
    private final Map<String, Response> routes = new ConcurrentHashMap<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";
    private volatile Map<String, String> responseHeaders = Map.of();
    private volatile long delayMillis;

    public StubHttpServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastPath.set(path);
            lastHeaders.set(exchange.getRequestHeaders());
            lastBody.set(body);
            requestLog.add(new Request(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders(), body));
            Response response = routes.getOrDefault(exchange.getRequestMethod() + " " + path,
                    new Response(status, responseBody, responseHeaders));
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // set y no add: una respuesta con su propio Content-Type (el XML de AWS STS) sustituye al de JSON.
            response.headers().forEach(exchange.getResponseHeaders()::set);
            exchange.sendResponseHeaders(response.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    public StubHttpServer respond(int status, String body) {
        return respond(status, body, Map.of());
    }

    /** Con cabeceras de más en la respuesta, como el WWW-Authenticate de un 401, o un Content-Type que no sea JSON. */
    public StubHttpServer respond(int status, String body, Map<String, String> headers) {
        this.status = status;
        this.responseBody = body;
        this.responseHeaders = Map.copyOf(headers);
        return this;
    }

    /** Tarda esto en contestar cada petición: para probar los plazos de quien llama. */
    public StubHttpServer delay(java.time.Duration delay) {
        this.delayMillis = delay.toMillis();
        return this;
    }

    /** La respuesta a un método y una ruta concretos («GET /v99.0/debug_token»); lo demás, la de respond(). */
    public StubHttpServer route(String method, String path, int status, String body) {
        routes.put(method + " " + path, new Response(status, body, Map.of()));
        return this;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String lastPath() {
        return lastPath.get();
    }

    public int requests() {
        return requests.get();
    }

    public String lastBody() {
        return lastBody.get();
    }

    public String lastHeader(String name) {
        Headers headers = lastHeaders.get();
        return headers == null ? null : headers.getFirst(name);
    }

    /** Todas las peticiones recibidas, en orden. */
    public List<Request> requestLog() {
        return List.copyOf(requestLog);
    }

    /** Las peticiones a un método y una ruta. */
    public List<Request> requestsTo(String method, String path) {
        return requestLog.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
