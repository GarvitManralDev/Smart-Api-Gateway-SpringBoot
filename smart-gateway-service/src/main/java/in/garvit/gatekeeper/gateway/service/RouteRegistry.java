package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import in.garvit.gatekeeper.gateway.model.CompiledRoute;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Service;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RouteRegistry {

    private final PathPatternParser parser = new PathPatternParser();

    private final AtomicReference<List<CompiledRoute>> routes =
            new AtomicReference<List<CompiledRoute>>(Collections.<CompiledRoute>emptyList());

    public void replaceAll(List<GatewayRoute> gatewayRoutes) {
        List<CompiledRoute> compiledRoutes = new ArrayList<CompiledRoute>();

        if(gatewayRoutes != null) {
            for(GatewayRoute route : gatewayRoutes) {
                // Skip a route with a bad pattern instead of dropping every route.
                try {
                    PathPattern pattern = parser.parse(route.getPathPattern());

                    compiledRoutes.add(new CompiledRoute(route, pattern,
                            sourcePrefix(route.getPathPattern())));
                }
                catch(RuntimeException exception) {
                    System.out.println("Skipping route " + route.getRouteId() +
                            ", invalid path pattern: " + route.getPathPattern());
                }
            }
        }

        Collections.sort(compiledRoutes, new Comparator<CompiledRoute>() {
            @Override
            public int compare(CompiledRoute first, CompiledRoute second) {
                return PathPattern.SPECIFICITY_COMPARATOR.compare(
                        first.getPathPattern(), second.getPathPattern());
            }
        });

        routes.set(Collections.unmodifiableList(compiledRoutes));
    }

    public Optional<CompiledRoute> find(String requestPath) {
        PathContainer path = PathContainer.parsePath(requestPath);

        for(CompiledRoute route : routes.get()) {
            if(route.getPathPattern().matches(path)) {
                return Optional.of(route);
            }
        }
        return Optional.empty();
    }

    // Literal part of the pattern before the first wildcard or {variable} segment.
    // "/acme/orders/**" -> "/acme/orders", "/acme/users/{id}" -> "/acme/users".
    private String sourcePrefix(String pathPattern) {
        StringBuilder prefix = new StringBuilder();

        for(String segment : pathPattern.split("/")) {
            if(segment.isEmpty()) {
                continue;
            }
            if(segment.contains("*") || segment.contains("{") || segment.contains("?")) {
                break;
            }
            prefix.append('/').append(segment);
        }
        return prefix.toString();
    }
}
