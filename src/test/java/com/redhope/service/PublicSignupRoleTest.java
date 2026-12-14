package com.redhope.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.redhope.dto.request.SignupRequest;
import com.redhope.entity.User;
import com.redhope.enums.Role;
import com.redhope.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.DataBinder;
import org.springframework.beans.MutablePropertyValues;

class PublicSignupRoleTest {
    @Test
    void submittedAdminRoleCannotChangeTheRegisteredRole() {
        var request = new SignupRequest();
        var values = new MutablePropertyValues();
        values.add("email", "signup@example.test");
        values.add("password", "synthetic-password");
        values.add("role", "ROLE_SUPER_ADMIN");
        values.add("role_id", "ROLE_SUPER_ADMIN");
        new DataBinder(request).bind(values);
        UserRepository users = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("synthetic-hash");
        when(users.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(Role.ROLE_USER, new AuthService(users, encoder).registerUser(request).getRole());
    }
    @Test
    void registrationAlwaysCreatesAUserRole() {
        UserRepository users = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("encoded-synthetic-password");
        when(users.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        SignupRequest request = new SignupRequest();
        request.setEmail("signup@example.test");
        request.setPassword("synthetic-password");
        User result = new AuthService(users, encoder).registerUser(request);
        assertEquals(Role.ROLE_USER, result.getRole());
        verify(users).save(result);
    }
}
