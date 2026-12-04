package dev.seomyeongin.ott.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 날짜마다 어떤 계절 · 기념일 줄이 나오는지 */
class HomeSeasonalTest {

    private static List<String> keys(String day) {
        return HomeRows.seasonalFor(LocalDate.parse(day)).stream().map(d -> d.key()).toList();
    }

    @Test
    void 크리스마스_시즌에는_크리스마스와_겨울() {
        assertThat(keys("2026-12-04")).containsExactly("christmas", "winter");
        assertThat(keys("2026-12-25")).containsExactly("christmas", "winter");
        assertThat(keys("2026-12-26")).containsExactly("new-year", "winter");
    }

    @Test
    void 해를_넘기는_기간과_짧은_기념일() {
        assertThat(keys("2027-01-02")).containsExactly("new-year", "winter");
        assertThat(keys("2027-01-04")).containsExactly("winter");
        assertThat(keys("2027-02-08")).containsExactly("valentine", "seollal", "winter").hasSize(HomeRows.SEASONAL_MAX);
        assertThat(keys("2027-02-14")).containsExactly("valentine", "winter");
        assertThat(keys("2026-11-11")).containsExactly("pepero-day");
        assertThat(keys("2026-11-08")).containsExactly("pepero-day", "autumn");   // 기념일이 계절보다 먼저
        assertThat(keys("2026-10-31")).containsExactly("halloween", "autumn");
    }

    @Test
    void 음력_명절은_해마다_적은_날짜로() {
        assertThat(keys("2027-02-05")).contains("seollal");
        assertThat(keys("2027-09-15")).containsExactly("chuseok");
        assertThat(keys("2027-09-20")).isEmpty();
        assertThat(keys("2026-06-10")).isEmpty();
    }
}
