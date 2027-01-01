package com.payengine.observability;

import java.util.List;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;

/**
 * Decides for traces without a parent. A few requests are chosen at random. What follows from one of
 * them is always recorded as well, so that no story ends in the middle.
 */
class SampleLinkedTraces implements Sampler {

    private final Sampler random;

    SampleLinkedTraces(double probability) {
        this.random = Sampler.traceIdRatioBased(probability);
    }

    @Override
    public SamplingResult shouldSample(Context parent, String traceId, String name, SpanKind kind,
            Attributes attributes, List<LinkData> links) {
        return links.stream().anyMatch(link -> link.getSpanContext().isSampled()) ? SamplingResult.recordAndSample()
                : random.shouldSample(parent, traceId, name, kind, attributes, links);
    }

    @Override
    public String getDescription() {
        return "SampleLinkedTraces{" + random.getDescription() + "}";
    }
}
