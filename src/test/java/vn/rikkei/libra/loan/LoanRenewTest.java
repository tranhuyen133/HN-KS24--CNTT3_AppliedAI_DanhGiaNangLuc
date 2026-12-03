package vn.rikkei.libra.loan;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LoanRenewTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long insertBook(String title) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO books (title, author, genre, published_year, total_copies, available_copies) "
                            + "VALUES (?, 'Author', 'NOVEL', 2020, 5, 4)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertLoan(long bookId, LocalDate borrowedAt, LocalDate dueDate, LocalDate returnedAt, int renewCount) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO loans (book_id, reader_email, borrowed_at, due_date, returned_at, renew_count) "
                            + "VALUES (?, 'reader.f1@example.com', ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, bookId);
            ps.setDate(2, Date.valueOf(borrowedAt));
            ps.setDate(3, Date.valueOf(dueDate));
            ps.setDate(4, returnedAt == null ? null : Date.valueOf(returnedAt));
            ps.setInt(5, renewCount);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    @Test
    void renewSuccessExtendsDueDateBy7DaysAndIncrementsRenewCount() throws Exception {
        long bookId = insertBook("F1 Renew Book");
        LocalDate today = LocalDate.now();
        LocalDate initialDue = today.plusDays(5);
        long loanId = insertLoan(bookId, today.minusDays(9), initialDue, null, 0);

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(loanId))
                .andExpect(jsonPath("$.bookId").value(bookId))
                .andExpect(jsonPath("$.bookTitle").value("F1 Renew Book"))
                .andExpect(jsonPath("$.readerEmail").value("reader.f1@example.com"))
                .andExpect(jsonPath("$.borrowedAt").value(today.minusDays(9).toString()))
                .andExpect(jsonPath("$.dueDate").value(initialDue.plusDays(7).toString()))
                .andExpect(jsonPath("$.returnedAt").isEmpty())
                .andExpect(jsonPath("$.renewCount").value(1));
    }

    @Test
    void renewDueTodayIsAllowed() throws Exception {
        long bookId = insertBook("F1 Due Today Book");
        LocalDate today = LocalDate.now();
        long loanId = insertLoan(bookId, today.minusDays(14), today, null, 0);

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));
    }

    @Test
    void thirdRenewFailsWithRenewLimit() throws Exception {
        long bookId = insertBook("F1 Limit Book");
        LocalDate today = LocalDate.now();
        LocalDate initialDue = today.plusDays(3);
        long loanId = insertLoan(bookId, today.minusDays(11), initialDue, null, 0);

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.renewCount").value(1))
                .andExpect(jsonPath("$.dueDate").value(initialDue.plusDays(7).toString()));

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.renewCount").value(2))
                .andExpect(jsonPath("$.dueDate").value(initialDue.plusDays(14).toString()));

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("RENEW_LIMIT"))
                .andExpect(jsonPath("$.path").value("/api/loans/" + loanId + "/renew"));
    }

    @Test
    void renewMissingLoanReturnsNotFound() throws Exception {
        mvc.perform(post("/api/loans/{id}/renew", 999999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void renewAlreadyReturnedTakesPrecedenceOverOverdueAndLimit() throws Exception {
        long bookId = insertBook("F1 Returned Book");
        LocalDate today = LocalDate.now();
        long loanId = insertLoan(bookId, today.minusDays(20), today.minusDays(6), today.minusDays(5), 2);

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));
    }

    @Test
    void renewOverdueTakesPrecedenceOverRenewLimit() throws Exception {
        long bookId = insertBook("F1 Overdue Book");
        LocalDate today = LocalDate.now();
        long loanId = insertLoan(bookId, today.minusDays(15), today.minusDays(1), null, 2);

        mvc.perform(post("/api/loans/{id}/renew", loanId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("OVERDUE"));
    }
}
