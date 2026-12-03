package vn.rikkei.helpdesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.rikkei.helpdesk.ticket.Ticket;
import vn.rikkei.helpdesk.ticket.TicketRepository;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:ticket-assign-test;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class TicketAssignTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TicketRepository tickets;

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "IN_PROGRESS"})
    void assignsAndPersistsActiveTicket(String initialStatus) throws Exception {
        Long id = createTicket(initialStatus, initialStatus.equals("OPEN") ? null : "old@helpdesk.vn");

        String response = assign(id, mapper.writeValueAsString(Map.of("assignee", "CS5@HelpDesk.VN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"))
                .andReturn().getResponse().getContentAsString();

        JsonNode assigned = mapper.readTree(response);
        assertThat(assigned.path("id").asLong()).isEqualTo(id);
        assertThat(readTicket(id)).isEqualTo(assigned);
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    void rejectsInvalidAssigneeWithoutUpdatingTicket(String body) throws Exception {
        Long id = createTicket("OPEN", null);
        JsonNode before = readTicket(id);

        assign(id, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));

        assertThat(readTicket(id)).isEqualTo(before);
    }

    private static Stream<String> invalidBodies() {
        String longEmail = "a@" + "x".repeat(60) + "." + "y".repeat(60) + "." + "z".repeat(23) + ".com";
        return Stream.of("{}", "{\"assignee\":null}", "{\"assignee\":\"\"}", "{\"assignee\":\"   \"}",
                "{\"assignee\":\"invalid-email\"}", "{\"assignee\":\"" + longEmail + "\"}");
    }

    @Test
    void rejectsMissingTicket() throws Exception {
        Long id = createTicket("OPEN", null);
        tickets.deleteById(id);

        assign(id, "{\"assignee\":\"cs5@helpdesk.vn\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED"})
    void rejectsInactiveTicketWithoutUpdatingIt(String initialStatus) throws Exception {
        Long id = createTicket("IN_PROGRESS", "old@helpdesk.vn");
        changeStatus(id, "RESOLVED");
        if (initialStatus.equals("CLOSED")) {
            changeStatus(id, "CLOSED");
        }
        JsonNode before = readTicket(id);

        assign(id, "{\"assignee\":\"cs5@helpdesk.vn\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        assertThat(readTicket(id)).isEqualTo(before);
    }

    private Long createTicket(String status, String assignee) {
        Ticket ticket = new Ticket();
        ticket.setCustomerEmail("customer@example.test");
        ticket.setSubject("Assignment test");
        ticket.setBody("A ticket for checking the assignment endpoint.");
        ticket.setPriority("MEDIUM");
        ticket.setStatus(status);
        ticket.setAssignee(assignee);
        ticket.setCreatedAt(LocalDateTime.now().withNano(0));
        return tickets.saveAndFlush(ticket).getId();
    }

    private ResultActions assign(Long id, String body) throws Exception {
        return mvc.perform(post("/api/tickets/{id}/assign", id)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void changeStatus(Long id, String newStatus) throws Exception {
        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("status", newStatus))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(newStatus));
    }

    private JsonNode readTicket(Long id) throws Exception {
        String response = mvc.perform(get("/api/tickets/{id}", id))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }
}
