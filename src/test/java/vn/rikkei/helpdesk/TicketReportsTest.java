package vn.rikkei.helpdesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.ticket.SlaBreachResponse;
import vn.rikkei.helpdesk.ticket.Ticket;
import vn.rikkei.helpdesk.ticket.TicketRepository;
import vn.rikkei.helpdesk.ticket.TicketStatsResponse;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TicketReportsTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TicketRepository tickets;
    @Autowired JdbcTemplate jdbc;

    @Test
    void slaBreachesUsesWholeHoursAndOrdersTiesByAscendingId() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0).minusMinutes(15);
        Ticket atThreshold = create("At threshold", "OPEN", "URGENT", now.minusHours(4));
        Ticket justOver = create("Just over", "OPEN", "URGENT", now.minusHours(5));
        Ticket sameOverage = create("Same overage", "IN_PROGRESS", "HIGH", now.minusHours(25));
        Ticket mostOverdue = create("Most overdue fixture", "OPEN", "LOW", now.minusHours(174));
        Ticket mediumOverdue = create("Medium overdue", "IN_PROGRESS", "MEDIUM", now.minusHours(74));
        Ticket resolved = create("Resolved fixture", "RESOLVED", "MEDIUM", now.minusHours(100));
        Ticket closed = create("Closed fixture", "CLOSED", "URGENT", now.minusHours(50));

        List<SlaBreachResponse> rows = Arrays.asList(mapper.readValue(getJson("/api/tickets/sla-breaches"),
                SlaBreachResponse[].class));
        assertThat(rows).extracting(SlaBreachResponse::id).doesNotContain(atThreshold.getId(), resolved.getId(), closed.getId());
        List<Long> expectedOrder = List.of(mostOverdue.getId(), mediumOverdue.getId(), justOver.getId(), sameOverage.getId());
        assertThat(rows).filteredOn(row -> expectedOrder.contains(row.id())).containsExactly(
                new SlaBreachResponse(mostOverdue.getId(), mostOverdue.getSubject(), "LOW", "OPEN",
                        mostOverdue.getCreatedAt(), 174, 168),
                new SlaBreachResponse(mediumOverdue.getId(), mediumOverdue.getSubject(), "MEDIUM", "IN_PROGRESS",
                        mediumOverdue.getCreatedAt(), 74, 72),
                new SlaBreachResponse(justOver.getId(), justOver.getSubject(), "URGENT", "OPEN",
                        justOver.getCreatedAt(), 5, 4),
                new SlaBreachResponse(sameOverage.getId(), sameOverage.getSubject(), "HIGH", "IN_PROGRESS",
                        sameOverage.getCreatedAt(), 25, 24));
    }

    @Test
    void statsReturnsAllKeysAndCountsMatchingDatabaseTotal() throws Exception {
        jdbc.update("update tickets set status = 'RESOLVED' where status = 'CLOSED'");
        jdbc.update("update tickets set priority = 'MEDIUM' where priority = 'LOW'");
        List<Ticket> database = tickets.findAll();

        TicketStatsResponse response = mapper.readValue(getJson("/api/tickets/stats"), TicketStatsResponse.class);

        assertThat(response.total()).isEqualTo(database.size());
        assertThat(response.byStatus()).containsOnlyKeys("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED")
                .containsEntry("CLOSED", 0L);
        assertThat(response.byPriority()).containsOnlyKeys("LOW", "MEDIUM", "HIGH", "URGENT")
                .containsEntry("LOW", 0L);
        for (Map.Entry<String, Long> count : response.byStatus().entrySet()) {
            assertThat(count.getValue()).isEqualTo(database.stream().filter(t -> t.getStatus().equals(count.getKey())).count());
        }
        for (Map.Entry<String, Long> count : response.byPriority().entrySet()) {
            assertThat(count.getValue()).isEqualTo(database.stream().filter(t -> t.getPriority().equals(count.getKey())).count());
        }
        assertThat(response.byStatus().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(response.total());
        assertThat(response.byPriority().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(response.total());
    }

    private String getJson(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private Ticket create(String subject, String status, String priority, LocalDateTime createdAt) {
        Ticket ticket = new Ticket();
        ticket.setSubject(subject);
        ticket.setBody("Ticket fixture for report verification.");
        ticket.setCustomerEmail("reports@example.test");
        ticket.setStatus(status);
        ticket.setPriority(priority);
        ticket.setCreatedAt(createdAt);
        return tickets.saveAndFlush(ticket);
    }
}
