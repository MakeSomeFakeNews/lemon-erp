package com.lemon.erp.framework.config;

import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtAuthenticationFilter jwtFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 异步请求（SSE 流式输出）结束时的 ASYNC 分派：原请求已鉴权，JWT 过滤器不再执行，这里放行
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/auth/login", "/auth/config", "/auth/captcha", "/error").permitAll()
                        .requestMatchers(HttpMethod.GET, WebMvcConfig.FILE_URL_PREFIX + "**").permitAll()
                        .requestMatchers(HttpMethod.GET, FileStorageService.STORAGE_URL_PREFIX + "**").permitAll()
                        // 大屏投屏链接：免登录只读，按链接令牌校验
                        .requestMatchers(HttpMethod.GET, "/screen-share/**").permitAll()
                        // 钉钉、企业微信、飞书授权登录：授权页地址和回调
                        .requestMatchers("/auth/im/**").permitAll()
                        // 微信小程序登录（解除绑定需要登录）
                        .requestMatchers("/auth/miniapp/config", "/auth/miniapp/login", "/auth/miniapp/choose", "/auth/miniapp/bind").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, resp, ex) ->
                                writeJson(resp, objectMapper, HttpServletResponse.SC_UNAUTHORIZED,
                                        R.fail(R.UNAUTHORIZED, Messages.get("framework.text.notSignedSessionHasExpired"))))
                        .accessDeniedHandler((req, resp, ex) ->
                                writeJson(resp, objectMapper, HttpServletResponse.SC_FORBIDDEN,
                                        R.fail(R.FORBIDDEN, Messages.get("framework.text.accessDeniedContactAdministrator")))))
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private static void writeJson(HttpServletResponse resp, ObjectMapper mapper, int status, R<?> body) throws IOException {
        resp.setStatus(status);
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(mapper.writeValueAsString(body));
    }
}
