package com.payengine.payment.review;

import java.util.List;

record ReviewPageResponse(List<ReviewResponse> content, int page, int size, long totalElements, int totalPages) {
}
