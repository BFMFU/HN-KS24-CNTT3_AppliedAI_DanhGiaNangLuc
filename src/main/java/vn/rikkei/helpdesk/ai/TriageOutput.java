package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.ai.TriageResponse.ArticleReference;
import vn.rikkei.helpdesk.ai.TriageService.CatalogArticle;

@Component
class TriageOutput {

    private static final Set<String> CATEGORIES = Set.of("ACCOUNT", "BILLING", "TECHNICAL", "SHIPPING");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    private static final int MAX_ARTICLES = 3;
    private static final int MAX_DRAFT_LENGTH = 1000;

    private final ObjectReader strictReader;

    TriageOutput(ObjectMapper mapper) {
        this.strictReader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    JsonNode read(String responseBody) {
        try {
            JsonNode envelope = strictReader.readTree(responseBody);
            if (envelope == null) {
                return null;
            }
            JsonNode content = envelope.path("choices").path(0).path("message").path("content");
            return content.isTextual() ? readObject(content.textValue()) : null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private JsonNode readObject(String content) {
        try {
            JsonNode object = strictReader.readTree(content);
            return object != null && object.isObject() ? object : null;
        } catch (JsonProcessingException ex) {
            return objectInText(content);
        }
    }

    private JsonNode objectInText(String content) {
        int start = 0;
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int index = 0; index < content.length(); index++) {
            char current = content.charAt(index);
            if (depth == 0) {
                if ((current == '{' || current == '[') && startsContainer(content, index + 1, current)) {
                    start = index;
                    depth = 1;
                }
                continue;
            }
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == '"') {
                    quoted = false;
                }
            } else if (current == '"') {
                quoted = true;
            } else if (current == '{' || current == '[') {
                depth++;
            } else if (current == '}' || current == ']') {
                depth--;
                if (depth == 0) {
                    try {
                        JsonNode candidate = strictReader.readTree(content.substring(start, index + 1));
                        if (candidate.isObject()) {
                            return candidate;
                        }
                    } catch (JsonProcessingException ex) {
                        // A later, complete object may follow this damaged one.
                    }
                }
            }
        }
        return null;
    }

    private static boolean startsContainer(String content, int index, char opener) {
        while (index < content.length() && Character.isWhitespace(content.charAt(index))) {
            index++;
        }
        if (index == content.length()) {
            return false;
        }
        char next = content.charAt(index);
        if (opener == '{') {
            return next == '"' || next == '}';
        }
        return switch (next) {
            case '{', '[', '"', ']', '-', 't', 'f', 'n' -> true;
            default -> next >= '0' && next <= '9';
        };
    }

    TriageResponse normalize(JsonNode object, List<CatalogArticle> catalog, String model) {
        String category = allowedValue(object.path("category"), CATEGORIES);
        String priority = allowedValue(object.path("priority"), PRIORITIES);
        return new TriageResponse(category, priority, articleReferences(object.path("articleIds"), catalog),
                draft(object.path("replyDraft")), category == null || priority == null, model);
    }

    private static String allowedValue(JsonNode node, Set<String> allowed) {
        if (!node.isTextual()) {
            return null;
        }
        String value = node.textValue().strip().toUpperCase(Locale.ROOT);
        return allowed.contains(value) ? value : null;
    }

    private static List<ArticleReference> articleReferences(JsonNode ids, List<CatalogArticle> catalog) {
        if (!ids.isArray()) {
            return List.of();
        }
        Map<Long, String> titles = new HashMap<>();
        catalog.forEach(article -> titles.put(article.id(), article.title()));
        Set<Long> seen = new HashSet<>();
        List<ArticleReference> result = new ArrayList<>();
        for (JsonNode node : ids) {
            if (node.isIntegralNumber() && node.canConvertToLong()) {
                long id = node.longValue();
                String title = titles.get(id);
                if (title != null && seen.add(id)) {
                    result.add(new ArticleReference(id, title));
                    if (result.size() == MAX_ARTICLES) {
                        break;
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    private static String draft(JsonNode node) {
        if (!node.isTextual()) {
            return "";
        }
        String text = node.textValue().strip();
        return text.codePointCount(0, text.length()) > MAX_DRAFT_LENGTH
                ? text.substring(0, text.offsetByCodePoints(0, MAX_DRAFT_LENGTH)) : text;
    }
}
