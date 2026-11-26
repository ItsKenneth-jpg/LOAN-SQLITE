package com.scc.util;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.Period;
import java.util.regex.Pattern;

public class ValidationUtil {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PH_PHONE_PATTERN = Pattern.compile("^(09|\\+639)\\d{9}$");
    // At least 8 chars, 1 uppercase, 1 lowercase, 1 digit, 1 special char
    private static final Pattern STRONG_PW_PATTERN = Pattern.compile("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%*?&#_]).{8,}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    public static void validateCredentials(String username, String password) {
        if (username == null || username.trim().length() < 6) {
            throw new IllegalArgumentException("Username must be at least 6 characters (or a valid email).");
        }
        if (password == null || !STRONG_PW_PATTERN.matcher(password).matches()) {
            throw new IllegalArgumentException("Password must be at least 8 characters with uppercase, lowercase, number, and special character.");
        }
    }

    public static void validateEmail(String email) {
        if (email == null || !EMAIL_PATTERN.matcher(email.trim()).matches()) {
            throw new IllegalArgumentException("Invalid email address format.");
        }
    }

    public static void validatePhContact(String phone) {
        if (phone == null || !PH_PHONE_PATTERN.matcher(phone.trim()).matches()) {
            throw new IllegalArgumentException("Invalid PH contact number. Use 09XXXXXXXXX or +639XXXXXXXXX.");
        }
    }

    public static int calculateAge(String birthdayIso) {
        LocalDate dob = LocalDate.parse(birthdayIso);
        int age = Period.between(dob, LocalDate.now()).getYears();
        if (age < 18) {
            throw new IllegalArgumentException("Applicant must be at least 18 years old (Calculated age: " + age + ").");
        }
        return age;
    }

    public static String generateRandomTransactionId(String prefix) {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        StringBuilder sb = new StringBuilder(prefix).append("-");
        for (int i = 0; i < 8; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        return sb.toString();
    }
}