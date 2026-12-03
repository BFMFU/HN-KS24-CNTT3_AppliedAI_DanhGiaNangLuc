package vn.rikkei.helpdesk.ticket;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.common.BadRequestException;
import vn.rikkei.helpdesk.common.BusinessException;
import vn.rikkei.helpdesk.common.PageResponse;
import vn.rikkei.helpdesk.common.ResourceNotFoundException;

@Service
@Transactional
public class TicketService {

    private static final List<String> ACTIVE_STATUSES = List.of("OPEN", "IN_PROGRESS");
    private static final Map<String, Integer> SLA_HOURS = Map.of("URGENT", 4, "HIGH", 24, "MEDIUM", 72, "LOW", 168);

    /** Các bước chuyển trạng thái được phép. */
    static final Map<String, List<String>> CHUYEN = Map.of(
            "OPEN", List.of("IN_PROGRESS"),
            "IN_PROGRESS", List.of("RESOLVED"),
            "RESOLVED", List.of("CLOSED", "IN_PROGRESS"),
            "CLOSED", List.of());

    private final TicketRepository ticketRepository;

    public TicketService(TicketRepository ticketRepository) {
        this.ticketRepository = ticketRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TicketResponse> search(String status, String priority, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new BadRequestException("page phải >= 0, size từ 1 đến 50");
        }
        PageRequest p = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        return PageResponse.from(ticketRepository.search(status, priority, p).map(TicketResponse::from));
    }

    @Transactional(readOnly = true)
    public List<SlaBreachResponse> slaBreaches() {
        LocalDateTime now = LocalDateTime.now();
        List<SlaBreachResponse> breaches = new ArrayList<>();
        for (Ticket ticket : ticketRepository.findByStatusIn(ACTIVE_STATUSES)) {
            Integer slaHours = SLA_HOURS.get(ticket.getPriority());
            long hoursOpen = Duration.between(ticket.getCreatedAt(), now).toHours();
            if (slaHours != null && hoursOpen > slaHours) {
                breaches.add(new SlaBreachResponse(ticket.getId(), ticket.getSubject(), ticket.getPriority(),
                        ticket.getStatus(), ticket.getCreatedAt(), hoursOpen, slaHours));
            }
        }
        breaches.sort(Comparator.comparingLong(SlaBreachResponse::overdueHours).reversed()
                .thenComparing(SlaBreachResponse::id));
        return breaches;
    }

    @Transactional(readOnly = true)
    public TicketStatsResponse stats() {
        Map<String, Long> byStatus = zeroCounts(List.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED"));
        Map<String, Long> byPriority = zeroCounts(List.of("LOW", "MEDIUM", "HIGH", "URGENT"));
        long total = 0;
        for (TicketRepository.TicketCount count : ticketRepository.countByStatusAndPriority()) {
            long size = count.getTicketCount();
            total += size;
            byStatus.computeIfPresent(count.getStatus(), (status, previous) -> previous + size);
            byPriority.computeIfPresent(count.getPriority(), (priority, previous) -> previous + size);
        }
        return new TicketStatsResponse(total, byStatus, byPriority);
    }

    private static Map<String, Long> zeroCounts(List<String> keys) {
        Map<String, Long> counts = new LinkedHashMap<>();
        keys.forEach(key -> counts.put(key, 0L));
        return counts;
    }

    @Transactional(readOnly = true)
    public TicketResponse getById(Long id) {
        return TicketResponse.from(tim(id));
    }

    public TicketResponse create(CreateTicketRequest req) {
        Ticket t = new Ticket();
        t.setCustomerEmail(req.customerEmail().trim().toLowerCase());
        t.setSubject(req.subject().trim());
        t.setBody(req.body().trim());
        t.setPriority(req.priority() == null ? "MEDIUM" : req.priority());
        t.setStatus("OPEN");
        t.setCreatedAt(LocalDateTime.now().withNano(0));
        return TicketResponse.from(ticketRepository.save(t));
    }

    public TicketResponse assign(Long id, AssignTicketRequest req) {
        Ticket ticket = findForUpdate(id);
        String status = ticket.getStatus();
        if (!"OPEN".equals(status) && !"IN_PROGRESS".equals(status)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Không thể phân công yêu cầu ở trạng thái " + status);
        }
        ticket.setAssignee(req.assignee());
        ticket.setStatus("IN_PROGRESS");
        return TicketResponse.from(ticket);
    }

    public TicketResponse changeStatus(Long id, String moi) {
        Ticket t = findForUpdate(id);
        if (!CHUYEN.get(t.getStatus()).contains(moi)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                    "Không chuyển được từ " + t.getStatus() + " sang " + moi);
        }
        t.setStatus(moi);
        if (moi.equals("RESOLVED")) {
            t.setResolvedAt(LocalDateTime.now().withNano(0));
        }
        if (moi.equals("IN_PROGRESS")) {
            t.setResolvedAt(null);
        }
        return TicketResponse.from(t);
    }

    Ticket tim(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> notFound(id));
    }

    private Ticket findForUpdate(Long id) {
        return ticketRepository.findForUpdateById(id)
                .orElseThrow(() -> notFound(id));
    }

    private ResourceNotFoundException notFound(Long id) {
        return new ResourceNotFoundException("Không tìm thấy yêu cầu hỗ trợ id=" + id);
    }
}
