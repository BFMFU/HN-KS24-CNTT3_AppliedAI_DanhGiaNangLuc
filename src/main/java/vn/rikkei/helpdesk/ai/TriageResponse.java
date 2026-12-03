package vn.rikkei.helpdesk.ai;

import java.util.List;

public record TriageResponse(String category, String priority, List<ArticleReference> articles,
                             String replyDraft, boolean needsReview, String model) {

    public record ArticleReference(Long id, String title) {
    }
}
