package com.scc;

import com.scc.dao.*;
import com.scc.util.ValidationUtil;

import java.sql.*;
import java.util.Scanner;

public class Main {
    private static final Scanner sc = new Scanner(System.in);

    public static void main(String[] args) {
        RegistrationServiceDao regDao = new RegistrationServiceDao();
        LoanServiceDao loanDao = new LoanServiceDao();
        SavingsServiceDao savDao = new SavingsServiceDao();

        try {
            savDao.runSessionMaintenanceChecks();
        } catch (Exception e) {
            System.err.println("Startup check warning: " + e.getMessage());
        }

        while (true) {
            System.out.println("\n================ LOAN & SAVINGS MANAGEMENT SYSTEM ================");
            System.out.println("1. Login");
            System.out.println("2. Register");
            System.out.println("3. Exit");
            System.out.print("Select option: ");

            String choice = sc.nextLine().trim();
            try {
                switch (choice) {
                    case "1" -> handleLogin(regDao, loanDao, savDao);
                    case "2" -> handleRegistration(regDao);
                    case "3" -> {
                        System.out.println("Exiting system. Goodbye!");
                        return;
                    }
                    default -> System.out.println("Invalid selection.");
                }
            } catch (Exception ex) {
                System.err.println("Error: " + ex.getMessage());
            }
        }
    }

    private static String promptRequired(String label) {
        while (true) {
            System.out.print(label + " (required): ");
            String val = sc.nextLine().trim();
            if (!val.isEmpty()) {
                return val;
            }
            System.out.println("  -> " + label + " is required.");
        }
    }

    private static void handleRegistration(RegistrationServiceDao regDao) throws SQLException {
        System.out.println("\n--- Registration ---");

        String accountType;
        while (true) {
            System.out.print("Account Type (Basic / Premium) (required): ");
            accountType = sc.nextLine().trim();
            if ("Basic".equalsIgnoreCase(accountType)) {
                accountType = "Basic";
                break;
            }
            if ("Premium".equalsIgnoreCase(accountType)) {
                accountType = "Premium";
                break;
            }
            System.out.println("  -> Enter Basic or Premium.");
        }

        String username = promptRequired("Username");
        String email = promptRequired("Email");
        ValidationUtil.validateEmail(email);

        String password = promptRequired("Password");
        String fullName = promptRequired("Name");
        String address = promptRequired("Address");

        System.out.print("Gender: ");
        String gender = sc.nextLine().trim();

        int age;
        String birthday;
        while (true) {
            birthday = promptRequired("Birthday (YYYY-MM-DD)");
            try {
                age = ValidationUtil.calculateAge(birthday);
                System.out.println("  -> Age: " + age);
                break;
            } catch (Exception ex) {
                System.out.println("  -> " + ex.getMessage());
            }
        }

        String contactNumber;
        while (true) {
            contactNumber = promptRequired("Contact Number");
            try {
                ValidationUtil.validatePhContact(contactNumber);
                break;
            } catch (IllegalArgumentException ex) {
                System.out.println("  -> " + ex.getMessage());
            }
        }

        String tinNumber = promptRequired("TIN Number");

        System.out.println("\n--- Bank Details ---");
        String bankName = promptRequired("Bank Name");
        String bankAccountNumber = promptRequired("Bank Account Number");
        System.out.println("  Note: Make sure the Card Holder's Name is correct to avoid transaction interruptions.");
        String cardHolderName = promptRequired("Card Holder's Name");

        System.out.println("\n--- Company Details ---");
        String companyName = promptRequired("Company Name");
        String companyAddress = promptRequired("Company Address");
        System.out.println("  Note: Put a number directed to HR to confirm employment.");
        String companyHrPhone = promptRequired("Company Phone Number");
        String position = promptRequired("Position");

        double monthlyEarnings;
        while (true) {
            String rawEarnings = promptRequired("Monthly Earnings");
            try {
                monthlyEarnings = Double.parseDouble(rawEarnings);
                if (monthlyEarnings < 0) {
                    System.out.println("  -> Amount cannot be negative.");
                    continue;
                }
                break;
            } catch (NumberFormatException ex) {
                System.out.println("  -> Enter a valid number.");
            }
        }

        System.out.println("\n--- Uploads ---");
        String proofOfBilling = promptRequired("Proof of Billing");
        String validIdPrimary = promptRequired("Valid ID Primary");
        String coe = promptRequired("COE");

        int userId = regDao.registerUser(
                username, email, password, accountType, fullName, address, gender,
                birthday, contactNumber, tinNumber,
                bankName, bankAccountNumber, cardHolderName,
                companyName, companyAddress, companyHrPhone, position, monthlyEarnings,
                proofOfBilling, validIdPrimary, coe
        );

        int adminId = ensureInitialAdminAccount(username, email, password, fullName);

        System.out.println("\nRegistration submitted.");
        System.out.println("User ID : " + userId);
        System.out.println("Age     : " + age);
        System.out.println("Status  : Pending");
        if (adminId > 0) {
            System.out.println("Admin ID: " + adminId + " (Automatically created and Active)");
        }
    }

    private static int ensureInitialAdminAccount(String username, String email, String password, String fullName) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) AS cnt FROM administrators")) {
                if (rs.next() && rs.getInt("cnt") > 0) {
                    return -1;
                }
            }

            String adminUsername = username + "_admin";
            String hash = Integer.toHexString(password.hashCode());
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO administrators (username, email, password_hash, full_name, role_title, is_active) VALUES (?, ?, ?, ?, 'System Administrator', 1)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, adminUsername);
                ps.setString(2, email);
                ps.setString(3, hash);
                ps.setString(4, fullName);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                return keys.next() ? keys.getInt(1) : -1;
            }
        }
    }

    private static void handleLogin(RegistrationServiceDao regDao, LoanServiceDao loanDao, SavingsServiceDao savDao) throws Exception {
        System.out.print("Username: ");
        String username = sc.nextLine().trim();
        System.out.print("Password: ");
        String password = sc.nextLine();

        if (username.length() < 6 || password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Username must be at least 6 characters and password is required.");
        }

        String hash = Integer.toHexString(password.hashCode());
        try (Connection conn = DatabaseConnection.getConnection()) {
            try (PreparedStatement aps = conn.prepareStatement(
                    "SELECT admin_id, full_name, role_title, is_active FROM administrators WHERE (username = ? OR email = ?) AND password_hash = ?")) {
                aps.setString(1, username);
                aps.setString(2, username);
                aps.setString(3, hash);
                ResultSet ars = aps.executeQuery();
                if (ars.next()) {
                    if (ars.getInt("is_active") != 1) {
                        System.out.println("Account is inactive.");
                        return;
                    }
                    int adminId = ars.getInt("admin_id");
                    System.out.printf("Logged in: %s (%s)%n", ars.getString("full_name"), ars.getString("role_title"));
                    handleAdminMenu(adminId, regDao, loanDao, savDao);
                    return;
                }
            }

            try (PreparedStatement ups = conn.prepareStatement(
                    "SELECT user_id, full_name, account_type, account_status FROM users WHERE (username = ? OR email = ?) AND password_hash = ?")) {
                ups.setString(1, username);
                ups.setString(2, username);
                ups.setString(3, hash);
                ResultSet urs = ups.executeQuery();
                if (urs.next()) {
                    int userId = urs.getInt("user_id");
                    System.out.printf("Logged in: %s | %s | %s%n",
                            urs.getString("full_name"), urs.getString("account_type"), urs.getString("account_status"));
                    handleUserMenu(userId, loanDao, savDao);
                } else {
                    System.out.println("Invalid credentials.");
                }
            }
        }
    }

    private static void handleUserMenu(int userId, LoanServiceDao loanDao, SavingsServiceDao savDao) throws Exception {
        savDao.runSessionMaintenanceChecks();

        while (true) {
            System.out.println("\n--- User Menu ---");
            System.out.println("1. Update Details");
            System.out.println("2. Apply for Loan");
            System.out.println("3. Current Bill & Pay");
            System.out.println("4. Billing History");
            System.out.println("5. Savings");
            System.out.println("6. Notifications");
            System.out.println("0. Logout");
            System.out.print("Select option: ");

            String c = sc.nextLine().trim();
            switch (c) {
                case "1" -> {
                    String addr = promptRequired("Address");
                    String phone;
                    while (true) {
                        phone = promptRequired("Contact Number");
                        try {
                            ValidationUtil.validatePhContact(phone);
                            break;
                        } catch (IllegalArgumentException ex) {
                            System.out.println("  -> " + ex.getMessage());
                        }
                    }
                    try (Connection conn = DatabaseConnection.getConnection();
                         PreparedStatement ps = conn.prepareStatement(
                                 "UPDATE users SET address = ?, contact_number = ?, updated_at = datetime('now') WHERE user_id = ?")) {
                        ps.setString(1, addr);
                        ps.setString(2, phone);
                        ps.setInt(3, userId);
                        ps.executeUpdate();
                    }
                    System.out.println("Details updated.");
                }
                case "2" -> {
                    System.out.print("Loan Amount: ");
                    double amt = Double.parseDouble(sc.nextLine().trim());
                    System.out.print("Payable Months: ");
                    int mos = Integer.parseInt(sc.nextLine().trim());
                    int loanId = loanDao.applyForLoan(userId, amt, mos);
                    System.out.println("Loan #" + loanId + " submitted.");
                }
                case "3" -> {
                    try (Connection conn = DatabaseConnection.getConnection();
                         PreparedStatement ps = conn.prepareStatement("""
                             SELECT bs.billing_id, bs.loan_id, bs.date_generated, bs.due_date,
                                    u.full_name, u.account_type, l.loaned_amount, l.received_amount,
                                    bs.principal_due, bs.interest_amount, bs.penalty_amount, bs.total_due, bs.status
                             FROM billing_statements bs
                             JOIN users u ON bs.user_id = u.user_id
                             JOIN loans l ON bs.loan_id = l.loan_id
                             WHERE bs.user_id = ? AND bs.status IN ('Pending', 'Overdue')
                             ORDER BY bs.due_date ASC
                         """)) {
                        ps.setInt(1, userId);
                        ResultSet rs = ps.executeQuery();
                        boolean any = false;
                        while (rs.next()) {
                            any = true;
                            System.out.printf("Bill #%d | Loan #%d | Gen: %s | Due: %s | %s (%s) | Loaned: %.2f | Received: %.2f | Principal: %.2f | Interest: %.2f | Penalty: %.2f | Total: %.2f | %s%n",
                                    rs.getInt("billing_id"), rs.getInt("loan_id"),
                                    rs.getString("date_generated"), rs.getString("due_date"),
                                    rs.getString("full_name"), rs.getString("account_type"),
                                    rs.getDouble("loaned_amount"), rs.getDouble("received_amount"),
                                    rs.getDouble("principal_due"), rs.getDouble("interest_amount"),
                                    rs.getDouble("penalty_amount"), rs.getDouble("total_due"),
                                    rs.getString("status"));
                        }
                        if (!any) {
                            System.out.println("No bills to pay");
                        } else {
                            System.out.print("Billing ID to pay (0 to skip): ");
                            int bid = Integer.parseInt(sc.nextLine().trim());
                            if (bid > 0) {
                                loanDao.payMonthlyBill(bid, userId);
                                System.out.println("Payment recorded.");
                            }
                        }
                    }
                }
                case "4" -> {
                    try (Connection conn = DatabaseConnection.getConnection();
                         PreparedStatement ps = conn.prepareStatement("""
                             SELECT billing_year, billing_month, billing_id, due_date, total_due, status
                             FROM billing_statements
                             WHERE user_id = ?
                             ORDER BY billing_year DESC, billing_month DESC, billing_id ASC
                         """)) {
                        ps.setInt(1, userId);
                        ResultSet rs = ps.executeQuery();
                        int lastYear = -1, lastMonth = -1;
                        while (rs.next()) {
                            int y = rs.getInt("billing_year");
                            int m = rs.getInt("billing_month");
                            if (y != lastYear) {
                                System.out.println("Year " + y);
                                lastYear = y;
                                lastMonth = -1;
                            }
                            if (m != lastMonth) {
                                System.out.printf("  Month %02d%n", m);
                                lastMonth = m;
                            }
                            System.out.printf("    Bill #%d | Due: %s | Total: %.2f | %s%n",
                                    rs.getInt("billing_id"), rs.getString("due_date"),
                                    rs.getDouble("total_due"), rs.getString("status"));
                        }
                    }
                }
                case "5" -> {
                    System.out.println("1. Deposit");
                    System.out.println("2. Request Withdrawal");
                    System.out.println("3. Transactions");
                    System.out.print("Select option: ");
                    String sub = sc.nextLine().trim();
                    if ("1".equals(sub)) {
                        System.out.print("Amount: ");
                        savDao.depositSavings(userId, Double.parseDouble(sc.nextLine().trim()));
                        System.out.println("Deposit completed.");
                    } else if ("2".equals(sub)) {
                        System.out.print("Amount: ");
                        String txId = savDao.requestWithdrawal(userId, Double.parseDouble(sc.nextLine().trim()));
                        System.out.println("Request submitted. ID: " + txId);
                    } else if ("3".equals(sub)) {
                        System.out.print("Filter (ALL / Deposit / Withdrawal / Money Back / ID): ");
                        String filter = sc.nextLine().trim();
                        printSavingsTransactions(userId, filter);
                    }
                }
                case "6" -> {
                    try (Connection conn = DatabaseConnection.getConnection();
                         PreparedStatement ps = conn.prepareStatement(
                                 "SELECT channel, subject, message, sent_at FROM notifications WHERE user_id = ? ORDER BY notification_id DESC")) {
                        ps.setInt(1, userId);
                        ResultSet rs = ps.executeQuery();
                        while (rs.next()) {
                            System.out.printf("[%s] %s | %s: %s%n",
                                    rs.getString("sent_at"), rs.getString("channel"),
                                    rs.getString("subject"), rs.getString("message"));
                        }
                    }
                }
                case "0" -> { return; }
                default -> System.out.println("Invalid selection.");
            }
        }
    }

    private static void handleAdminMenu(int adminId, RegistrationServiceDao regDao, LoanServiceDao loanDao, SavingsServiceDao savDao) throws Exception {
        while (true) {
            System.out.println("\n--- Admin Menu ---");
            System.out.println("1. Review Registration");
            System.out.println("2. Block Email");
            System.out.println("3. Review Loan");
            System.out.println("4. Review Withdrawal");
            System.out.println("5. Money Back & Earnings");
            System.out.println("6. Users");
            System.out.println("7. Savings Transactions");
            System.out.println("8. Create Admin");
            System.out.println("0. Logout");
            System.out.print("Select option: ");

            String c = sc.nextLine().trim();
            switch (c) {
                case "1" -> {
                    System.out.print("Application ID: "); int appId = Integer.parseInt(sc.nextLine().trim());
                    System.out.print("BIR valid (true/false): "); boolean bir = Boolean.parseBoolean(sc.nextLine().trim());
                    System.out.print("HR valid (true/false): "); boolean hr = Boolean.parseBoolean(sc.nextLine().trim());
                    System.out.print("Documents valid (true/false): "); boolean docs = Boolean.parseBoolean(sc.nextLine().trim());
                    String reason = "";
                    if (!bir || !hr || !docs) {
                        System.out.print("Reason: ");
                        reason = sc.nextLine().trim();
                    }
                    regDao.adminReviewRegistration(appId, adminId, bir, hr, docs, reason);
                    System.out.println("Review saved.");
                }
                case "2" -> {
                    System.out.print("Email: "); String em = sc.nextLine().trim();
                    System.out.print("Reason: "); String rsn = sc.nextLine().trim();
                    regDao.blockEmail(em, adminId, rsn);
                    System.out.println("Email blocked.");
                }
                case "3" -> {
                    System.out.print("Loan ID: "); int lid = Integer.parseInt(sc.nextLine().trim());
                    System.out.print("Approve (true/false): "); boolean app = Boolean.parseBoolean(sc.nextLine().trim());
                    System.out.print("Remarks: "); String rem = sc.nextLine().trim();
                    loanDao.adminReviewLoan(lid, adminId, app, rem);
                    System.out.println("Decision saved.");
                }
                case "4" -> {
                    System.out.print("No.: "); int txNo = Integer.parseInt(sc.nextLine().trim());
                    System.out.print("Approve (true/false): "); boolean app = Boolean.parseBoolean(sc.nextLine().trim());
                    System.out.print("Remarks: "); String rem = sc.nextLine().trim();
                    savDao.adminReviewWithdrawal(txNo, adminId, app, rem);
                    System.out.println("Decision saved.");
                }
                case "5" -> {
                    System.out.print("Fiscal Year: "); int fy = Integer.parseInt(sc.nextLine().trim());
                    System.out.print("Annual Income: "); double inc = Double.parseDouble(sc.nextLine().trim());
                    savDao.distributeAnnualMoneyBack(fy, inc, adminId);

                    try (Connection conn = DatabaseConnection.getConnection();
                         Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery("SELECT COALESCE(SUM(total_annual_income), 0) AS total_inc, COALESCE(SUM(money_back_pool_2pct), 0) AS total_mb FROM company_annual_earnings")) {
                        if (rs.next()) {
                            System.out.printf("Total Earnings: %.2f | 2%% Pool: %.2f%n",
                                    rs.getDouble("total_inc"), rs.getDouble("total_mb"));
                        }
                    }
                }
                case "6" -> {
                    try (Connection conn = DatabaseConnection.getConnection();
                         Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery("""
                             SELECT u.user_id, u.full_name, u.email, u.account_type, u.account_status,
                                    COALESCE(sa.current_balance, 0) AS sav_bal,
                                    (SELECT COUNT(*) FROM loans l WHERE l.user_id = u.user_id) AS loan_cnt,
                                    (SELECT COUNT(*) FROM billing_statements b WHERE b.user_id = u.user_id) AS bill_cnt
                             FROM users u
                             LEFT JOIN savings_accounts sa ON u.user_id = sa.user_id
                             ORDER BY u.user_id
                         """)) {
                        while (rs.next()) {
                            System.out.printf("#%d | %s | %s | %s | %s | Savings: %.2f | Loans: %d | Bills: %d%n",
                                    rs.getInt("user_id"), rs.getString("full_name"), rs.getString("email"),
                                    rs.getString("account_type"), rs.getString("account_status"),
                                    rs.getDouble("sav_bal"), rs.getInt("loan_cnt"), rs.getInt("bill_cnt"));
                        }
                    }
                    System.out.print("User ID to edit (0 to skip): ");
                    int targetUid = Integer.parseInt(sc.nextLine().trim());
                    if (targetUid > 0) {
                        System.out.print("Account Type (Basic/Premium): "); String nType = sc.nextLine().trim();
                        System.out.print("Status (Pending/Active/Disabled): "); String nStatus = sc.nextLine().trim();
                        try (Connection conn = DatabaseConnection.getConnection();
                             PreparedStatement ps = conn.prepareStatement(
                                     "UPDATE users SET account_type = ?, account_status = ?, updated_at = datetime('now') WHERE user_id = ?")) {
                            ps.setString(1, nType);
                            ps.setString(2, nStatus);
                            ps.setInt(3, targetUid);
                            ps.executeUpdate();
                        }
                        if ("Premium".equals(nType)) {
                            try (Connection conn = DatabaseConnection.getConnection();
                                 PreparedStatement ps = conn.prepareStatement(
                                         "INSERT OR IGNORE INTO savings_accounts (user_id, current_balance) VALUES (?, 0.0)")) {
                                ps.setInt(1, targetUid);
                                ps.executeUpdate();
                            }
                        }
                        System.out.println("User updated.");
                    }
                }
                case "7" -> printSavingsTransactions(null, "ALL");
                case "8" -> handleCreateAdmin();
                case "0" -> { return; }
                default -> System.out.println("Invalid selection.");
            }
        }
    }

    private static void handleCreateAdmin() throws SQLException {
        System.out.print("Username: "); String u = sc.nextLine().trim();
        System.out.print("Email: "); String e = sc.nextLine().trim();
        System.out.print("Password: "); String p = sc.nextLine();
        System.out.print("Name: "); String fn = sc.nextLine().trim();
        System.out.print("Role: "); String rt = sc.nextLine().trim();

        if (u.length() < 6 || p.isEmpty()) {
            throw new IllegalArgumentException("Username must be at least 6 characters and password is required.");
        }
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO administrators (username, email, password_hash, full_name, role_title, is_active) VALUES (?, ?, ?, ?, ?, 1)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, u);
            ps.setString(2, e);
            ps.setString(3, Integer.toHexString(p.hashCode()));
            ps.setString(4, fn);
            ps.setString(5, rt);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            System.out.println("Admin ID: " + (keys.next() ? keys.getInt(1) : -1));
        }
    }

    private static void printSavingsTransactions(Integer userId, String filter) throws SQLException {
        StringBuilder sql = new StringBuilder("""
            SELECT st.no, st.transaction_id, u.full_name, st.category, st.amount, st.status, st.created_at
            FROM savings_transactions st
            JOIN users u ON st.user_id = u.user_id
            WHERE 1=1
        """);
        if (userId != null) sql.append(" AND st.user_id = ?");
        if (!"ALL".equalsIgnoreCase(filter)) {
            if ("Deposit".equalsIgnoreCase(filter) || "Withdrawal".equalsIgnoreCase(filter) || "Money Back".equalsIgnoreCase(filter)) {
                sql.append(" AND LOWER(st.category) = LOWER(?)");
            } else {
                sql.append(" AND st.transaction_id LIKE ?");
            }
        }
        sql.append(" ORDER BY st.no ASC");

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            if (userId != null) ps.setInt(idx++, userId);
            if (!"ALL".equalsIgnoreCase(filter)) {
                if ("Deposit".equalsIgnoreCase(filter) || "Withdrawal".equalsIgnoreCase(filter) || "Money Back".equalsIgnoreCase(filter)) {
                    ps.setString(idx++, filter);
                } else {
                    ps.setString(idx++, "%" + filter + "%");
                }
            }
            ResultSet rs = ps.executeQuery();
            System.out.printf("%-5s | %-15s | %-18s | %-12s | %-10s | %-10s | %-19s%n",
                    "No.", "Transaction ID", "User", "Category", "Amount", "Status", "Date");
            while (rs.next()) {
                System.out.printf("%-5d | %-15s | %-18s | %-12s | %-10.2f | %-10s | %-19s%n",
                        rs.getInt("no"), rs.getString("transaction_id"), rs.getString("full_name"),
                        rs.getString("category"), rs.getDouble("amount"), rs.getString("status"),
                        rs.getString("created_at"));
            }
        }
    }
}