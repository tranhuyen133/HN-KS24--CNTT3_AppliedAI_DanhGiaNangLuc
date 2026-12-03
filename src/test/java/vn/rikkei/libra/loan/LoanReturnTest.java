package vn.rikkei.libra.loan;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class LoanReturnTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long insertBook(String title, int total, int available) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO books (title, author, genre, published_year, total_copies, available_copies) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, "Test Author");
            ps.setString(3, "NOVEL");
            ps.setInt(4, 2020);
            ps.setInt(5, total);
            ps.setInt(6, available);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertActiveLoan(long bookId, String readerEmail, LocalDate borrowedAt, LocalDate dueDate) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO loans (book_id, reader_email, borrowed_at, due_date, returned_at, renew_count) "
                            + "VALUES (?, ?, ?, ?, NULL, 0)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, bookId);
            ps.setString(2, readerEmail);
            ps.setDate(3, Date.valueOf(borrowedAt));
            ps.setDate(4, Date.valueOf(dueDate));
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    @Test
    void returnBookIncreasesAvailableCopiesAndRejectsDuplicateReturn() throws Exception {
        long bookId = insertBook("B3 Test Book", 4, 2);
        LocalDate today = LocalDate.now();
        long loanId = insertActiveLoan(bookId, "reader.b3@example.com", today.minusDays(3), today.plusDays(11));

        // Trả sách lần đầu: returnedAt = hôm nay, availableCopies tăng từ 2 lên 3
        mvc.perform(post("/api/loans/{id}/return", loanId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(loanId))
                .andExpect(jsonPath("$.bookId").value(bookId))
                .andExpect(jsonPath("$.returnedAt").value(today.toString()));

        mvc.perform(get("/api/books/{id}", bookId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCopies").value(3));

        // Trả lại lần nữa: 409 ALREADY_RETURNED
        mvc.perform(post("/api/loans/{id}/return", loanId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));
    }
}
