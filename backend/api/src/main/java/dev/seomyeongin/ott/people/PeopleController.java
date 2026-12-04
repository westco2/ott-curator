package dev.seomyeongin.ott.people;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.seomyeongin.ott.people.PeopleMapper.FullCredits;
import dev.seomyeongin.ott.source.tmdb.TmdbApiException;

/** 작품 전체 출연 · 제작진, 사람별 작품 (누구나 볼 수 있다) */
@RestController
@RequestMapping("/api")
public class PeopleController {

    private final PeopleService people;

    public PeopleController(PeopleService people) {
        this.people = people;
    }

    @GetMapping("/titles/{id}/credits")
    public ResponseEntity<FullCredits> credits(@PathVariable long id) {
        return ResponseEntity.of(people.titleCredits(id));
    }

    @GetMapping("/people/{id}")
    public PeopleService.PersonPage person(@PathVariable int id) {
        return people.person(id);
    }

    /** TMDB에 없는 사람은 404, 그 밖의 TMDB 오류(연결 실패 등)는 502 */
    @ExceptionHandler(TmdbApiException.class)
    ProblemDetail tmdbFailed(TmdbApiException e) {
        return e.isNotFound() ? ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "찾을 수 없어요")
                : ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "TMDB에서 받아 오지 못했어요");
    }
}
