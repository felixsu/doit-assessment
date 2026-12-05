package com.example.cil.ops.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Minimal access control for the slice (auth hardening is out of scope):
 * <ul>
 *   <li>Operator dashboard and ops JSON: GET only, one read-only {@code guest} account (role VIEWER).</li>
 *   <li>Canonical read API: open (consumer authentication is out of scope).</li>
 *   <li>Internal triggers and the vendor webhook endpoint: open, demo only.</li>
 *   <li>Debugger page ({@code cil.demo.enabled}): the guest also holds role DEMO and may use it,
 *       with CSRF protection. It is test tooling, kept apart from the operator view.</li>
 *   <li>Everything else, including any non-GET request to the dashboard, is denied.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/internal/**", "/adapters/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/v1/organizations", "/v1/organizations/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/", "/ops/**", "/v1/ops/**").hasRole("VIEWER")
                        .requestMatchers("/debug", "/debug/**").hasRole("DEMO")
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll())
                .formLogin(form -> form.defaultSuccessUrl("/", true).permitAll())
                .httpBasic(Customizer.withDefaults())
                .logout(logout -> logout.permitAll())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/internal/**", "/adapters/**"));
        return http.build();
    }

    @Bean
    UserDetailsService users(@Value("${cil.ops.guest-username}") String username,
                             @Value("${cil.ops.guest-password}") String password,
                             @Value("${cil.demo.enabled:true}") boolean demoEnabled) {
        String[] roles = demoEnabled ? new String[] {"VIEWER", "DEMO"} : new String[] {"VIEWER"};
        return new InMemoryUserDetailsManager(User.withUsername(username)
                .password("{noop}" + password)
                .roles(roles)
                .build());
    }
}
