package com.infobip.openapi.mcp.infrastructure.metrics;

import com.infobip.openapi.mcp.openapi.tool.FullOperation;
import io.micrometer.core.instrument.Timer;
import org.springframework.http.HttpStatusCode;

public interface MetricService {

    interface Timer {
        void timeToolCall(FullOperation fullOperation, boolean isError);

        void timeApiCall(FullOperation fullOperation, HttpStatusCode httpStatusCode);
    }

    interface PromptTimer {
        void timePromptCall(String promptName, boolean isError);

        void timeResolveCall(String promptName, HttpStatusCode httpStatusCode);
    }

    interface ResourceTimer {
        void timeResourceCall(String resourceName, boolean isError);

        void timeReadCall(String resourceName, HttpStatusCode httpStatusCode);
    }

    interface LiveReloadTimer {
        void record(String status);
    }

    void recordToolCall(FullOperation fullOperation);

    void recordApiCall(FullOperation fullOperation, HttpStatusCode httpStatusCode);

    Timer startTimer();

    void recordPromptCall(String promptName);

    void recordPromptResolveCall(String promptName, HttpStatusCode httpStatusCode);

    PromptTimer startPromptTimer();

    void recordResourceCall(String resourceName);

    void recordResourceReadCall(String resourceName, HttpStatusCode httpStatusCode);

    ResourceTimer startResourceTimer();

    void recordLiveReloadExecution(String status);

    LiveReloadTimer startLiveReloadTimer();

    /**
     * Records the outcome of a local JWT verification.
     *
     * @param outcome one of {@code valid}, {@code invalid} or {@code unavailable}
     * @param reason  bounded reason of a rejection, or {@code none} when there is none
     */
    default void recordJwtVerification(String outcome, String reason) {}

    /**
     * Records the outcome of checking that a token carries all the scopes that the API requires.
     *
     * @param outcome either {@code sufficient} or {@code insufficient}
     * @param reason  {@code NO_SCOPES} when the token carried no scopes at all, {@code MISSING_SCOPES} when it carried
     *                some but not all required ones, or {@code none} when the check passed
     */
    default void recordScopeCheck(String outcome, String reason) {}
}
