package com.smartcity.reports.security;

import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import com.smartcity.reports.user.persistence.UserRepository;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class JwtAuthenticationFilterTest {
    final JwtService jwt = mock(JwtService.class);
    final UserRepository users = mock(UserRepository.class);
    final RequestAttributeSecurityContextRepository repository = new RequestAttributeSecurityContextRepository();
    final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users, repository);

    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

    @Test void validIdentitySurvivesRedispatchWithoutSessionOrSecondValidation() throws Exception {
        var user = new User("fixture@tests.invalid", "Fixture", "unused", UserRole.CITIZEN);
        user.setId(UUID.randomUUID());
        when(jwt.parseAndValidate("fixture-token")).thenReturn(new JwtClaims(user.getId(), user.getEmail(),
                UserRole.CITIZEN, Instant.now(), Instant.now().plusSeconds(60)));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer fixture-token");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) ->
                assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(user));

        // Simulate SecurityContextHolderFilter clearing the REQUEST thread, then loading
        // the saved request attribute on ASYNC before the JWT filter and authorization.
        SecurityContextHolder.clearContext();
        request.setDispatcherType(DispatcherType.ASYNC);
        request.setAsyncStarted(true);
        SecurityContextHolder.setContext(repository.loadDeferredContext(request).get());
        filter.doFilter(request, response, (req, res) ->
                assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(user));
        verify(jwt, times(1)).parseAndValidate("fixture-token");
        verify(users, times(1)).findById(user.getId());
        assertThat(request.getSession(false)).isNull();
    }

    @Test void invalidTokenDoesNotPersistAuthenticationOrContinueChain() throws Exception {
        when(jwt.parseAndValidate("invalid-fixture")).thenThrow(new InvalidJwtException("Invalid signature"));
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer invalid-fixture");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> { throw new AssertionError("Invalid token reached chain"); });
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(repository.containsContext(request)).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(users);
    }
}
