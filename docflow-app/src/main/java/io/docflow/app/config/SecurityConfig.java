package io.docflow.app.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/health", "/api/v1/version").permitAll()
                .requestMatchers("/api/openapi.json", "/api/openapi.json/**",
                                 "/api/docs/**", "/api/swagger-ui/**").permitAll()
                .requestMatchers("/api/actuator/health").permitAll()
                .requestMatchers("/ui/login", "/ui/assets/**").permitAll()
                .requestMatchers("/atelier/**").authenticated()
                .requestMatchers("/client/**").authenticated()
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/ui/login")
                .defaultSuccessUrl("/atelier", true)
                .permitAll()
            )
            .logout(logout -> logout
                .logoutUrl("/ui/logout")
                .logoutSuccessUrl("/ui/login?logout")
                .permitAll()
            )
            .rememberMe(rm -> rm
                .key("docflow-remember-me-key-change-in-prod")
                .tokenValiditySeconds(30 * 24 * 3600)  // 30 days
            )
            .csrf(csrf -> csrf
                .ignoringRequestMatchers("/api/v1/**")  // API uses token auth
            )
            .httpBasic(basic -> {});  // allow Basic auth for API key testing

        return http.build();
    }
}
