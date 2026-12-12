package com.biyelunwen.iaas.config;

import com.biyelunwen.iaas.security.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final Environment environment;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        boolean swaggerEnabled = Boolean.parseBoolean(environment.getProperty("iaas.swagger.enabled", "false"));
        String cloudMode = environment.getProperty("cloud.mode", "mock");
        boolean swaggerAllowed = swaggerEnabled && "mock".equalsIgnoreCase(cloudMode.trim());

        if (!swaggerAllowed) {
            registry.addInterceptor(new HandlerInterceptor() {
                        @Override
                        public boolean preHandle(HttpServletRequest request,
                                                 HttpServletResponse response,
                                                 Object handler) throws Exception {
                            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                            response.setContentType("application/json;charset=UTF-8");
                            response.getWriter().write("{\"code\":404,\"message\":\"接口文档未开启\"}");
                            return false;
                        }
                    })
                    .addPathPatterns(
                            "/swagger-ui.html",
                            "/swagger-ui/**",
                            "/v3/api-docs",
                            "/v3/api-docs/**"
                    );
        }

        if (!authInterceptor.isReady()) {
            return;
        }
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns(
                        "/api/v1/health",
                        "/api/v1/auth/login",
                        "/api/v1/obs/public/presigned",
                        "/error"
                );
    }
}
