package vn.rikkei.libra.loan;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class ReaderLoanTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long insertBook(String title) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO books (title, author, genre, published_year, total_copies, available_copies) "
                            + "VALUES (?, 'Author', 'SCIENCE', 2021, 5, 3)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private long insertLoan(long bookId, String email, LocalDate borrowedAt, LocalDate dueDate,
                            LocalDate returnedAt, int renewCount) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO loans (book_id, reader_email, borrowed_at, due_date, returned_at, renew_count) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, bookId);
            ps.setString(2, email);
            ps.setDate(3, Date.valueOf(borrowedAt));
            ps.setDate(4, Date.valueOf(dueDate));
            ps.setDate(5, returnedAt == null ? null : Date.valueOf(returnedAt));
            ps.setInt(6, renewCount);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    @Test
    void readerLoansSortedAndCalculatedWithOverdueReturnedEarlyLateAndDueToday() throws Exception {
        String email = "f2.reader.test@example.com";
        LocalDate today = LocalDate.now();
        long b1 = insertBook("F2 Book 1");
        long b2 = insertBook("F2 Book 2");

        // Chèn không theo thứ tự dueDate để kiểm tra sắp xếp dueDate ASC, id ASC
        // 1. Hạn hôm nay -> ACTIVE, overdueDays=0, lateFee=0 (dueDate = today)
        long dueTodayId = insertLoan(b1, email, today.minusDays(14), today, null, 1);
        // 2. Quá hạn chưa trả 4 ngày -> OVERDUE, overdueDays=4, lateFee=20000 (dueDate = today - 4)
        long overdueId = insertLoan(b2, email, today.minusDays(18), today.minusDays(4), null, 0);
        // 3. Trả muộn 3 ngày -> RETURNED, overdueDays=3, lateFee=15000 (dueDate = today - 10)
        long returnedLateId = insertLoan(b1, email, today.minusDays(24), today.minusDays(10), today.minusDays(7), 0);
        // 4. Trả sớm 3 ngày -> RETURNED, overdueDays=0, lateFee=0 (dueDate = today - 10, cùng dueDate nhưng id lớn hơn)
        long returnedEarlyId = insertLoan(b2, email, today.minusDays(24), today.minusDays(10), today.minusDays(13), 2);

        // Không lọc status: đúng thứ tự dueDate tăng dần, trùng dueDate theo id tăng dần
        mvc.perform(get("/api/readers/{email}/loans", email))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[*].id", contains(
                        (int) returnedLateId, (int) returnedEarlyId, (int) overdueId, (int) dueTodayId)))
                // Kiểm tra trả muộn (index 0)
                .andExpect(jsonPath("$[0].bookId").value(b1))
                .andExpect(jsonPath("$[0].bookTitle").value("F2 Book 1"))
                .andExpect(jsonPath("$[0].status").value("RETURNED"))
                .andExpect(jsonPath("$[0].overdueDays").value(3))
                .andExpect(jsonPath("$[0].lateFee").value(15000))
                // Kiểm tra trả sớm (index 1)
                .andExpect(jsonPath("$[1].status").value("RETURNED"))
                .andExpect(jsonPath("$[1].renewCount").value(2))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0))
                // Kiểm tra quá hạn chưa trả (index 2)
                .andExpect(jsonPath("$[2].status").value("OVERDUE"))
                .andExpect(jsonPath("$[2].overdueDays").value(4))
                .andExpect(jsonPath("$[2].lateFee").value(20000))
                // Kiểm tra hạn hôm nay (index 3)
                .andExpect(jsonPath("$[3].status").value("ACTIVE"))
                .andExpect(jsonPath("$[3].overdueDays").value(0))
                .andExpect(jsonPath("$[3].lateFee").value(0));

        // Lọc theo từng status
        mvc.perform(get("/api/readers/{email}/loans", email).param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(dueTodayId));

        mvc.perform(get("/api/readers/{email}/loans", email).param("status", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(overdueId));

        mvc.perform(get("/api/readers/{email}/loans", email).param("status", "RETURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].id", contains((int) returnedLateId, (int) returnedEarlyId)));
    }

    @Test
    void readerWithNoLoansReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/readers/{email}/loans", "chua.muon.bao.gio@example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void invalidStatusReturnsBadRequestApiError() throws Exception {
        mvc.perform(get("/api/readers/{email}/loans", "f2.any@example.com")
                        .param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.path").value("/api/readers/f2.any@example.com/loans"));
    }
}
