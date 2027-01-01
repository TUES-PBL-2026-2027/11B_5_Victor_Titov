package tracker.backend.gtfs;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlainTextTest {

    @Test
    void keepsParagraphsAndLists() {
        assertThat(PlainText.fromHtml("<p>От 04:30&nbsp; ч.</p><p><strong>Линия № 3</strong> спира:</p>"
                + "<ul><li>първо<br>място</li><li><p>второ</p></li></ul><p>&nbsp;</p><p>Край</p>"))
                .isEqualTo("От 04:30 ч.\nЛиния № 3 спира:\n• първо\nмясто\n• второ\nКрай");
    }

    @Test
    void nothingExecutableIsLeft() {
        assertThat(PlainText.fromHtml("<p onclick=\"x()\">Текст<script>alert(1)</script><img src=x onerror=alert(1)></p>")).isEqualTo("Текст");
    }

    @Test
    void plainTextStaysAsItIs() {
        assertThat(PlainText.fromHtml("бул. „Витоша“ 5 & 7")).isEqualTo("бул. „Витоша“ 5 & 7");
        assertThat(PlainText.fromHtml(" ")).isEmpty();
    }
}
