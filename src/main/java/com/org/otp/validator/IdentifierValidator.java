package com.org.otp.validator;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import lombok.extern.slf4j.Slf4j;

import java.util.regex.Pattern;

@Slf4j
public class IdentifierValidator implements ConstraintValidator<ValidIdentifier, String> {

    private static final PhoneNumberUtil PHONE_UTIL = PhoneNumberUtil.getInstance();
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}$");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) return false;

        // Try phone (E.164 starts with +)
        if (value.startsWith("+")) {
            return isValidE164Phone(value);
        }

        // Try email
        return EMAIL_PATTERN.matcher(value).matches();
    }

    private boolean isValidE164Phone(String phone) {
        try {
            var number = PHONE_UTIL.parse(phone, null);
            return PHONE_UTIL.isValidNumber(number)
                    && PHONE_UTIL.format(number, PhoneNumberUtil.PhoneNumberFormat.E164).equals(phone);
        } catch (NumberParseException e) {
            log.debug("Invalid phone number: {}", phone);
            return false;
        }
    }
}
