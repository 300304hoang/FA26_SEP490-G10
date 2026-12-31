package com.jeps.unittest;

import com.jeps.modules.auth.dto.CompleteProfileRequest;
import com.jeps.modules.auth.dto.RegisterRequest;
import com.jeps.modules.profile.dto.EditProfileRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class AccountValidationTest {
    private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "bad", "a@localhost", "a@b..vn", "a@@b.vn"})
    void invalidEmailHasOneError(String email) {
        assertThat(validator.validateValue(RegisterRequest.class, "email", email)).hasSize(1);
    }

    @Test
    void validEmailAndOptionalProfilePhone() {
        assertThat(validator.validateValue(RegisterRequest.class, "email", "a.b+test@example.vn")).isEmpty();
        assertThat(validator.validateValue(EditProfileRequest.class, "phone", "")).isEmpty();
    }

    @Test
    void allPhoneFormsRejectTenZeros() {
        for (Class<?> form : new Class<?>[]{RegisterRequest.class, CompleteProfileRequest.class, EditProfileRequest.class}) {
            assertThat(validator.validateValue(form, "phone", "0000000000")).hasSize(1);
            assertThat(validator.validateValue(form, "phone", "0901234567")).isEmpty();
        }
    }
}
