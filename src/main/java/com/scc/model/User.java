package com.scc.model;

public class User {
    private int userId;
    private String username;
    private String email;
    private String fullName;
    private String accountType;
    private String accountStatus;

    public User() {
    }

    public User(int userId, String username, String email, String fullName, String accountType, String accountStatus) {
        this.userId = userId;
        this.username = username;
        this.email = email;
        this.fullName = fullName;
        this.accountType = accountType;
        this.accountStatus = accountStatus;
    }

    public int getUserId() {
        return userId;
    }

    public void setUserId(int userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getAccountType() {
        return accountType;
    }

    public void setAccountType(String accountType) {
        this.accountType = accountType;
    }

    public String getAccountStatus() {
        return accountStatus;
    }

    public void setAccountStatus(String accountStatus) {
        this.accountStatus = accountStatus;
    }
}