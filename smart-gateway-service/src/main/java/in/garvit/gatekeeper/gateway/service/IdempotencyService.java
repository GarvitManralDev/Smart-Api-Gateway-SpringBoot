package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import in.garvit.gatekeeper.gateway.exception.GatewayPolicyException;
import in.garvit.gatekeeper.gateway.model.StoredResponse;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

@Service
public class IdempotencyService {

    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final Duration LOCK_TTL = Duration.ofMinutes(1);
    private static final Duration RESPONSE_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public String key(GatewayRoute route, String idempotencyKey) {
        if(idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required for this route", "IDEMPOTENCY_KEY_MISSING");
        }
        return "gateway:idempotency:" + route.getOrganizationId() + ":" + route.getRouteId() + ":" + idempotencyKey;
    }

    // Returns the stored response to replay, or null when this request should be forwarded.
    public StoredResponse begin(String key) {
        try {
            Boolean locked = redisTemplate.opsForValue().setIfAbsent(key, IN_PROGRESS, LOCK_TTL);
            if(Boolean.TRUE.equals(locked)) {
                return null;
            }

            String value = redisTemplate.opsForValue().get(key);
            if(value == null || IN_PROGRESS.equals(value)) {
                throw new GatewayPolicyException(HttpStatus.CONFLICT,
                        "A request with this Idempotency-Key is already in progress", "IDEMPOTENCY_CONFLICT");
            }
            return objectMapper.readValue(value, StoredResponse.class);
        }
        catch(GatewayPolicyException exception) {
            throw exception;
        }
        catch(Exception exception) {
            throw unavailable();
        }
    }

    public void complete(String key, int status, HttpHeaders headers, byte[] body) {
        try {
            StoredResponse response = new StoredResponse(status, headers.asMultiValueMap(), body);
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(response), RESPONSE_TTL);
        }
        catch(Exception exception) {
            // The target already handled the request, so return its response anyway.
            System.out.println("Could not store response for idempotency key " + key);
        }
    }

    // Lets the client retry with the same key when the request failed.
    public void release(String key) {
        try {
            redisTemplate.delete(key);
        }
        catch(Exception exception) {
            System.out.println("Could not release idempotency key " + key);
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Idempotency is temporarily unavailable", "POLICY_UNAVAILABLE");
    }
}
