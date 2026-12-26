package mm.api;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Separate process roles share the domain model and transactional store. */
@Component
final class ServiceBoundary extends OncePerRequestFilter {
    enum Role { ALL, ADMISSION, WORKER, RESULTS }
    private final Role role;
    private final byte[] internal;

    ServiceBoundary(@Value("${mm.role:ALL}") Role role,
                    @Value("${mm.worker.enabled}") boolean workers) {
        this.role=role;
        this.internal=Boolean.getBoolean("mm.release")?
                System.getenv("MM_INTERNAL_KEY").getBytes(java.nio.charset.StandardCharsets.UTF_8):null;
        if(internal!=null&&role==Role.ALL)throw new IllegalArgumentException("Release requires split roles");
        if (role!=Role.ALL && workers!=(role==Role.WORKER))
            throw new IllegalArgumentException("Only the worker role may run automatic matching");
    }

    static Role owner(String method,String path) {
        if ("PUT".equals(method) && path.matches("/api/matches/[a-fA-F0-9-]+")) return Role.WORKER;
        if (path.matches("/api/(players|queue)(/[a-zA-Z0-9-]+)?")) return Role.ADMISSION;
        if (path.equals("/api/worker")) return Role.WORKER;
        if (path.matches("/api/ranked/(seasons|rollout|leaderboard|players/[0-9]+)")) return Role.RESULTS;
        if (path.matches("/api/integrity(/[0-9]+(/reviews)?)?")) return Role.RESULTS;
        if (path.matches("/api/matches(/[a-fA-F0-9-]+(/(result|telemetry|location))?)?")) return Role.RESULTS;
        return null;
    }

    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,
                                              FilterChain chain) throws ServletException,IOException {
        if(internal!=null){
            String value=request.getHeader("X-Internal-Key");
            if(value==null||!java.security.MessageDigest.isEqual(internal,value.getBytes(java.nio.charset.StandardCharsets.UTF_8))){
                response.setStatus(403);
                return;
            }
        }
        if (role!=Role.ALL && !request.getRequestURI().equals("/internal/ready")
                && !request.getRequestURI().equals("/internal/metrics")
                && owner(request.getMethod(),request.getRequestURI())!=role) {
            response.setStatus(404);
            return;
        }
        chain.doFilter(request,response);
    }
}



