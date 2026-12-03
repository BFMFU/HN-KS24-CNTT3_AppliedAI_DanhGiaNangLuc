package vn.rikkei.helpdesk.ticket;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

public record AssignTicketRequest(
        @NotBlank(message = "assignee là bắt buộc")
        @Email(message = "Email không hợp lệ")
        @Size(max = 150, message = "assignee tối đa 150 ký tự") String assignee) {

    public AssignTicketRequest {
        if (assignee != null) {
            assignee = assignee.toLowerCase(Locale.ROOT);
        }
    }
}
