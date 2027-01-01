package com.payengine.account.simulation;

import java.util.List;

record SimulationRunPage(List<SimulationRunSummary> content, int page, int size, long totalElements,
        int totalPages) {
}
