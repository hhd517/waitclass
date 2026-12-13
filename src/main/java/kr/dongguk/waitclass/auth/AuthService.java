package kr.dongguk.waitclass.auth;

import kr.dongguk.waitclass.config.AppProperties;
import kr.dongguk.waitclass.error.UnauthorizedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * FUNC-16 login, FUNC-17 logout, FUNC-18 authenticate.
 * 비밀번호는 BCrypt 해시로만 비교한다. 로그인하면 추측할 수 없는 무작위 토큰을 발급하고,
 * 토큰은 서버 메모리에 만료 시각과 함께 보관한다 (서버를 재시작하면 다시 로그인).
 */
@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 아이디가 없을 때도 같은 시간만큼 해시 비교를 해서 아이디 존재 여부가 응답 시간으로 드러나지 않게 함 */
    private static final String DUMMY_HASH = BCRYPT.encode("dummy-password");

    private final AuthRepository repo;
    private final AppProperties props;
    private final Map<String, Principal> sessions = new ConcurrentHashMap<>();

    public AuthService(AuthRepository repo, AppProperties props) {
        this.repo = repo;
        this.props = props;
    }

    public record LoginResult(String token, Principal principal) {}

    public LoginResult login(Principal.Role role, String loginId, String password) {
        if (loginId == null || password == null) throw invalid();
        Principal p;
        if (role == Principal.Role.ADMIN) {
            var cred = repo.findAdmin(loginId.trim());                                    // QRY-27
            if (!BCRYPT.matches(password, cred.map(AuthRepository.AdminCredential::passwordHash).orElse(DUMMY_HASH))
                    || cred.isEmpty()) throw invalid();
            p = new Principal(role, null, cred.get().adminId(), cred.get().name(), expiry());
        } else {
            long id;
            try { id = Long.parseLong(loginId.trim()); } catch (NumberFormatException e) { BCRYPT.matches(password, DUMMY_HASH); throw invalid(); }
            var cred = repo.findStudent(id);                                              // QRY-26
            if (!BCRYPT.matches(password, cred.map(AuthRepository.StudentCredential::passwordHash).orElse(DUMMY_HASH))
                    || cred.isEmpty()) throw invalid();
            p = new Principal(role, cred.get().studentId(), null, cred.get().name(), expiry());
        }
        String token = newToken();
        sessions.put(token, p);
        return new LoginResult(token, p);
    }

    /** 만료된 토큰 정리: 쓰이지 않고 남은 토큰이 메모리에 쌓이지 않도록 주기적으로 삭제 (기본 10분마다) */
    @Scheduled(fixedDelayString = "${app.auth.cleanup-interval-ms:600000}",
               initialDelayString = "${app.auth.cleanup-interval-ms:600000}")
    public int purgeExpired() {
        Instant now = Instant.now();
        int before = sessions.size();
        sessions.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
        int removed = before - sessions.size();
        if (removed > 0) log.info("만료 토큰 정리: {}개 삭제, 남은 토큰 {}개", removed, sessions.size());
        return removed;
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    /** 토큰 검증. 없거나 만료되면 401 */
    public Principal authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("UNAUTHORIZED", "로그인이 필요합니다.");
        }
        Principal p = sessions.get(token);
        if (p == null) throw new UnauthorizedException("UNAUTHORIZED", "로그인이 필요합니다. 다시 로그인하세요.");
        if (Instant.now().isAfter(p.expiresAt())) {
            sessions.remove(token);
            throw new UnauthorizedException("TOKEN_EXPIRED", "로그인 시간이 만료됐습니다. 다시 로그인하세요.");
        }
        return p;
    }

    private Instant expiry() {
        return Instant.now().plusSeconds(props.auth().tokenTtlSeconds());
    }

    private static UnauthorizedException invalid() {
        return new UnauthorizedException("INVALID_CREDENTIALS", "아이디 또는 비밀번호가 올바르지 않습니다.");
    }

    private static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
