package kr.dongguk.waitclass.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@Access(Access.Level.AUTHENTICATED)
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    public record LoginRequest(@NotNull Principal.Role role, @NotBlank String loginId, @NotBlank String password) {}

    @Access(Access.Level.PUBLIC)
    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest req) {
        AuthService.LoginResult r = auth.login(req.role(), req.loginId(), req.password());
        return view(r.token(), r.principal());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest req) {
        auth.logout(AuthInterceptor.bearer(req));
        return Map.of("result", "LOGGED_OUT");
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest req) {
        return view(null, (Principal) req.getAttribute(AuthInterceptor.PRINCIPAL));
    }

    private static Map<String, Object> view(String token, Principal p) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (token != null) m.put("token", token);
        m.put("role", p.role().name());
        if (p.studentId() != null) m.put("studentId", p.studentId());
        m.put("name", p.name());
        m.put("expiresAt", p.expiresAt().toString());
        return m;
    }
}
