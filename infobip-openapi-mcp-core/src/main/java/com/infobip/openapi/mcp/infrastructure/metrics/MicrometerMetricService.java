package com.infobip.openapi.mcp.infrastructure.metrics;

import com.infobip.openapi.mcp.openapi.tool.FullOperation;
import com.infobip.openapi.mcp.openapi.tool.naming.NamingStrategy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;

public class MicrometerMetricService implements MetricService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MicrometerMetricService.class);

    private final MeterRegistry meterRegistry;
    private final NamingStrategy namingStrategy;

    public MicrometerMetricService(MeterRegistry meterRegistry, NamingStrategy namingStrategy) {
        this.meterRegistry = meterRegistry;
        this.namingStrategy = namingStrategy;
    }

    @Override
    public void recordToolCall(FullOperation fullOperation) {
        try {
            var toolName = namingStrategy.name(fullOperation);
            var operationId = fullOperation.operation().getOperationId();
            var tags = List.of(Tag.of("tool_name", toolName), Tag.of("operation_id", operationId));
            meterRegistry.counter("com.infobip.openapi.tool.call", tags).increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record tool call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public void recordApiCall(FullOperation fullOperation, HttpStatusCode httpStatusCode) {
        try {
            var operationId = fullOperation.operation().getOperationId();
            var tags = List.of(
                    Tag.of("operation_id", operationId), Tag.of("status_code", String.valueOf(httpStatusCode.value())));
            meterRegistry.counter("com.infobip.openapi.api.call", tags).increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record API call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public Timer startTimer() {
        var sample = io.micrometer.core.instrument.Timer.start(meterRegistry);
        return new Timer() {
            @Override
            public void timeToolCall(FullOperation fullOperation, boolean isError) {
                try {
                    var toolName = namingStrategy.name(fullOperation);
                    var operationId = fullOperation.operation().getOperationId();
                    var tags = List.of(
                            Tag.of("tool_name", toolName),
                            Tag.of("operation_id", operationId),
                            Tag.of("is_error", String.valueOf(isError)));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.tool.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record tool call duration metric: {}", e.getMessage(), e);
                }
            }

            @Override
            public void timeApiCall(FullOperation fullOperation, HttpStatusCode httpStatusCode) {
                try {
                    var operationId = fullOperation.operation().getOperationId();
                    var tags = List.of(
                            Tag.of("operation_id", operationId),
                            Tag.of("status_code", String.valueOf(httpStatusCode.value())));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.api.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record API call duration metric: {}", e.getMessage(), e);
                }
            }
        };
    }

    @Override
    public void recordPromptCall(String promptName) {
        try {
            var tags = List.of(Tag.of("prompt_name", promptName));
            meterRegistry.counter("com.infobip.openapi.prompt.call", tags).increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record prompt call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public void recordPromptResolveCall(String promptName, HttpStatusCode httpStatusCode) {
        try {
            var tags = List.of(
                    Tag.of("prompt_name", promptName), Tag.of("status_code", String.valueOf(httpStatusCode.value())));
            meterRegistry
                    .counter("com.infobip.openapi.prompt.resolve.call", tags)
                    .increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record prompt resolve call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public PromptTimer startPromptTimer() {
        var sample = io.micrometer.core.instrument.Timer.start(meterRegistry);
        return new PromptTimer() {
            @Override
            public void timePromptCall(String promptName, boolean isError) {
                try {
                    var tags = List.of(Tag.of("prompt_name", promptName), Tag.of("is_error", String.valueOf(isError)));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.prompt.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record prompt call duration metric: {}", e.getMessage(), e);
                }
            }

            @Override
            public void timeResolveCall(String promptName, HttpStatusCode httpStatusCode) {
                try {
                    var tags = List.of(
                            Tag.of("prompt_name", promptName),
                            Tag.of("status_code", String.valueOf(httpStatusCode.value())));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.prompt.resolve.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record prompt resolve call duration metric: {}", e.getMessage(), e);
                }
            }
        };
    }

    @Override
    public void recordResourceCall(String resourceName) {
        try {
            var tags = List.of(Tag.of("resource_name", resourceName));
            meterRegistry.counter("com.infobip.openapi.resource.call", tags).increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record resource call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public void recordResourceReadCall(String resourceName, HttpStatusCode httpStatusCode) {
        try {
            var tags = List.of(
                    Tag.of("resource_name", resourceName),
                    Tag.of("status_code", String.valueOf(httpStatusCode.value())));
            meterRegistry
                    .counter("com.infobip.openapi.resource.read.call", tags)
                    .increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record resource read call metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public ResourceTimer startResourceTimer() {
        var sample = io.micrometer.core.instrument.Timer.start(meterRegistry);
        return new ResourceTimer() {
            @Override
            public void timeResourceCall(String resourceName, boolean isError) {
                try {
                    var tags =
                            List.of(Tag.of("resource_name", resourceName), Tag.of("is_error", String.valueOf(isError)));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.resource.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record resource call duration metric: {}", e.getMessage(), e);
                }
            }

            @Override
            public void timeReadCall(String resourceName, HttpStatusCode httpStatusCode) {
                try {
                    var tags = List.of(
                            Tag.of("resource_name", resourceName),
                            Tag.of("status_code", String.valueOf(httpStatusCode.value())));
                    sample.stop(meterRegistry.timer("com.infobip.openapi.resource.read.call.duration", tags));
                } catch (Exception e) {
                    LOGGER.error("Failed to record resource read call duration metric: {}", e.getMessage(), e);
                }
            }
        };
    }

    @Override
    public void recordLiveReloadExecution(String status) {
        try {
            var tags = List.of(Tag.of("status", status));
            meterRegistry
                    .counter("com.infobip.openapi.live_reload.executions", tags)
                    .increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record live reload execution metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public LiveReloadTimer startLiveReloadTimer() {
        var sample = io.micrometer.core.instrument.Timer.start(meterRegistry);
        return status -> {
            try {
                var tags = List.of(Tag.of("status", status));
                sample.stop(meterRegistry.timer("com.infobip.openapi.live_reload.duration", tags));
            } catch (Exception e) {
                LOGGER.error("Failed to record live reload duration metric: {}", e.getMessage(), e);
            }
        };
    }

    @Override
    public void recordJwtVerification(String outcome, String reason) {
        try {
            var tags = List.of(Tag.of("outcome", outcome), Tag.of("reason", reason));
            meterRegistry
                    .counter("com.infobip.openapi.auth.jwt.verification", tags)
                    .increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record JWT verification metric: {}", e.getMessage(), e);
        }
    }

    @Override
    public void recordScopeCheck(String outcome, String reason) {
        try {
            var tags = List.of(Tag.of("outcome", outcome), Tag.of("reason", reason));
            meterRegistry.counter("com.infobip.openapi.auth.scope.check", tags).increment();
        } catch (Exception e) {
            LOGGER.error("Failed to record scope check metric: {}", e.getMessage(), e);
        }
    }
}
