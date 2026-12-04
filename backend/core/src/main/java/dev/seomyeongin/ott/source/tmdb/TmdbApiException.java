package dev.seomyeongin.ott.source.tmdb;

public class TmdbApiException extends RuntimeException {

    private final int status;

    public TmdbApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public TmdbApiException(String message, Throwable cause) {
        super(message, cause);
        this.status = -1;
    }

    /** HTTP 상태 코드. 네트워크 오류면 -1 */
    public int status() {
        return status;
    }

    public boolean isNotFound() {
        return status == 404;
    }
}
