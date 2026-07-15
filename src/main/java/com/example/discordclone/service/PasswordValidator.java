package com.example.discordclone.service;

import java.util.regex.Pattern;

public class PasswordValidator {

    // минимум 8 символов, только буквы (любого языка, включая русские и польские) и цифры,
    // никаких @#$%^& и т.п.
    private static final Pattern PATTERN = Pattern.compile("^[\\p{L}\\p{N}]{8,}$");

    public static boolean isValid(String password) {
        return password != null && PATTERN.matcher(password).matches();
    }
}
