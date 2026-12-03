package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.client.ManagementApiClient;
import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry) {

        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        refresh();
    }

    // On failure the gateway keeps serving the routes it already has.
    public synchronized void refresh() {
        try {
            List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();

            routeRegistry.replaceAll(routes);

            System.out.println("Gateway loaded " + routes.size() + " active routes");
        }
        catch(Exception exception) {
            System.out.println("Could not load routes from API Management: " + exception.getMessage());
        }
    }
}
