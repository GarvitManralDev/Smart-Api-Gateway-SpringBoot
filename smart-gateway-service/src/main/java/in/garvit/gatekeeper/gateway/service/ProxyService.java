package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import in.garvit.gatekeeper.gateway.exception.GatewayPolicyException;
import in.garvit.gatekeeper.gateway.model.CompiledRoute;
import in.garvit.gatekeeper.gateway.model.UpstreamResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

@Service
public class ProxyService {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public UpstreamResponse forward(CompiledRoute compiledRoute, String method, String path, String query,
                                    HttpHeaders headers, byte[] body) {
        GatewayRoute route = compiledRoute.getGatewayRoute();

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(targetUri(compiledRoute, path, query))
                .timeout(Duration.ofMillis(route.getResponseTimeoutMs()))
                .method(method, body.length == 0
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));

        for(String name : headers.headerNames()) {
            for(String value : headers.get(name)) {
                builder.header(name, value);
            }
        }

        try {
            HttpResponse<byte[]> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofByteArray());

            HttpHeaders responseHeaders = new HttpHeaders();
            response.headers().map().forEach(responseHeaders::addAll);

            return new UpstreamResponse(response.statusCode(), responseHeaders, response.body());
        }
        catch(HttpTimeoutException exception) {
            throw new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT,
                    "Target did not respond in time", "TARGET_TIMEOUT");
        }
        catch(InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unreachable();
        }
        catch(Exception exception) {
            throw unreachable();
        }
    }

    // /acme/orders/** -> targetPathPrefix /api/orders: /acme/orders/5?x=1 -> {base}/api/orders/5?x=1
    private URI targetUri(CompiledRoute compiledRoute, String path, String query) {
        GatewayRoute route = compiledRoute.getGatewayRoute();

        String remainder = path.substring(compiledRoute.getSourcePathPrefix().length());
        String prefix = route.getTargetPathPrefix();
        if(prefix.endsWith("/") && remainder.startsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }

        String base = route.getTargetBaseUrl();
        if(base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }

        return URI.create(base + prefix + remainder + (query == null ? "" : "?" + query));
    }

    private GatewayPolicyException unreachable() {
        return new GatewayPolicyException(HttpStatus.BAD_GATEWAY,
                "Target could not be reached", "TARGET_ERROR");
    }
}
