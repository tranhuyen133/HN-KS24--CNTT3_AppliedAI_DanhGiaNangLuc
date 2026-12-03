package vn.rikkei.libra.book;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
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
class BookSearchTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long insertBook(String title, String author, String genre, int year, int total, int available) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO books (title, author, genre, published_year, total_copies, available_copies) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, author);
            ps.setString(3, genre);
            ps.setInt(4, year);
            ps.setInt(5, total);
            ps.setInt(6, available);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    @Test
    void searchMatchesTitleAndAuthorCaseInsensitivelyWithGenreAndPaging() throws Exception {
        long id1 = insertBook("B1 Unique Holmes Case", "Arthur Conan Doyle", "DETECTIVE", 1892, 3, 2);
        long id2 = insertBook("B1 Cosmos Theory", "B1 Unique Hawking", "SCIENCE", 1988, 2, 2);
        long id3 = insertBook("B1 Another Detective", "B1 Unique Hawking", "DETECTIVE", 1995, 4, 4);

        // Tìm theo title không phân biệt hoa thường
        mvc.perform(get("/api/books").param("keyword", "unique holmes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(id1));

        // Tìm theo author không phân biệt hoa thường, sắp theo id tăng dần
        mvc.perform(get("/api/books").param("keyword", "unique hawking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].id", contains((int) id2, (int) id3)));

        // Kết hợp keyword + genre + phân trang
        mvc.perform(get("/api/books")
                        .param("keyword", "UNIQUE HAWKING")
                        .param("genre", "science")
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id2));

        // Không truyền keyword (null) vẫn hoạt động bình thường
        mvc.perform(get("/api/books")
                        .param("genre", "DETECTIVE")
                        .param("page", "0")
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.hasEntry("id", (int) id1))))
                .andExpect(jsonPath("$.content", org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.hasEntry("id", (int) id3))));
    }
}
