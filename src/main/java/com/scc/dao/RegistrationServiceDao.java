package com.scc.dao;

import com.scc.util.ValidationUtil;
import java.sql.*;

public class RegistrationServiceDao {

    public int registerUser(
            String username, String email, String rawPassword,
            String accountType, String fullName, String address, String gender,
            String birthday, String contactNumber, String tinNumber,
            String bankName, String bankAcctNo, String cardHolderName,
            String companyName, String companyAddress, String companyHrPhone,
            String position, double monthlyEarnings,
            String proofOfBillingPath, String validIdPath, String coePath
    ) throws SQLException {

        ValidationUtil.validateCredentials(username, rawPassword);
        ValidationUtil.validateEmail(email);
        ValidationUtil.validatePhContact(contactNumber);
        int calculatedAge = ValidationUtil.calculateAge(birthday);

        if (!"Basic".equals(accountType) && !"Premium".equals(accountType)) {
            throw new IllegalArgumentException("Account Type must be 'Basic' or 'Premium'.");
        }

        System.out.println("[Notice] Please make sure Card Holder's Name ('" + cardHolderName + "') is correct to avoid transaction interruptions.");
        System.out.println("[Notice] Please ensure Company Phone ('" + companyHrPhone + "') is directed to HR to confirm employment.");
        System.out.println("[Info] Calculated Age: " + calculatedAge);

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // 1. Check blocked emails
                try (PreparedStatement chkBlock = conn.prepareStatement("SELECT 1 FROM blocked_emails WHERE email = ?")) {
                    chkBlock.setString(1, email);
                    if (chkBlock.executeQuery().next()) {
                        throw new SQLException("Registration blocked: This email address is blocked.");
                    }
                }

                // 2. Enforce max 50 Premium members cap
                if ("Premium".equals(accountType)) {
                    try (PreparedStatement chkPrem = conn.prepareStatement(
                            "SELECT COUNT(*) FROM users WHERE account_type = 'Premium' AND account_status != 'Disabled'")) {
                        ResultSet rs = chkPrem.executeQuery();
                        if (rs.next() && rs.getInt(1) >= 50) {
                            throw new SQLException("Premium membership limit reached (Max 50 members). Please register as Basic.");
                        }
                    }
                }

                // 3. Insert user with Pending status
                int userId;
                try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO users (username, email, password_hash, account_type, account_status,
                                       full_name, address, gender, birthday, contact_number, tin_number)
                    VALUES (?, ?, ?, ?, 'Pending', ?, ?, ?, ?, ?, ?)
                """, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, username);
                    ps.setString(2, email);
                    ps.setString(3, Integer.toHexString(rawPassword.hashCode()));
                    ps.setString(4, accountType);
                    ps.setString(5, fullName);
                    ps.setString(6, address);
                    ps.setString(7, gender);
                    ps.setString(8, birthday);
                    ps.setString(9, contactNumber);
                    ps.setString(10, tinNumber);
                    ps.executeUpdate();
                    ResultSet keys = ps.getGeneratedKeys();
                    if (!keys.next()) throw new SQLException("Failed to create user.");
                    userId = keys.getInt(1);
                }

                // 4. Insert Bank Details
                try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO bank_details (user_id, bank_name, bank_account_number, card_holder_name)
                    VALUES (?, ?, ?, ?)
                """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, bankName);
                    ps.setString(3, bankAcctNo);
                    ps.setString(4, cardHolderName);
                    ps.executeUpdate();
                }

                // 5. Insert Employment Details
                try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO employment_details (user_id, company_name, company_address, company_hr_phone, position, monthly_earnings)
                    VALUES (?, ?, ?, ?, ?, ?)
                """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, companyName);
                    ps.setString(3, companyAddress);
                    ps.setString(4, companyHrPhone);
                    ps.setString(5, position);
                    ps.setDouble(6, monthlyEarnings);
                    ps.executeUpdate();
                }

                // 6. Insert Registration Application & 3 Required Uploads
                int appId;
                try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO registration_applications (user_id, requested_type, status)
                    VALUES (?, ?, 'Pending')
                """, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, userId);
                    ps.setString(2, accountType);
                    ps.executeUpdate();
                    ResultSet keys = ps.getGeneratedKeys();
                    appId = keys.next() ? keys.getInt(1) : -1;
                }

                insertDoc(conn, appId, "Proof of Billing", proofOfBillingPath);
                insertDoc(conn, appId, "Valid ID Primary", validIdPath);
                insertDoc(conn, appId, "COE", coePath);

                conn.commit();
                return userId;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    private void insertDoc(Connection conn, int appId, String type, String path) throws SQLException {
        if (path == null || path.isBlank()) {
            throw new SQLException("Required upload missing: " + type);
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO user_documents (application_id, document_type, file_path) VALUES (?, ?, ?)")) {
            ps.setInt(1, appId);
            ps.setString(2, type);
            ps.setString(3, path);
            ps.executeUpdate();
        }
    }

    public void adminReviewRegistration(int appId, int adminId, boolean birValid, boolean hrValid,
                                        boolean docsValid, String rejectionReason) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int userId;
                String reqType;
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT user_id, requested_type FROM registration_applications WHERE application_id = ?")) {
                    q.setInt(1, appId);
                    ResultSet rs = q.executeQuery();
                    if (!rs.next()) throw new SQLException("Application not found.");
                    userId = rs.getInt("user_id");
                    reqType = rs.getString("requested_type");
                }

                boolean approved = birValid && hrValid && docsValid;
                if (approved) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE registration_applications
                        SET status = 'Approved', tin_verified_bir = 1, company_verified_hr = 1,
                            reviewed_by_admin_id = ?, reviewed_at = datetime('now')
                        WHERE application_id = ?
                    """)) {
                        ps.setInt(1, adminId);
                        ps.setInt(2, appId);
                        ps.executeUpdate();
                    }

                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE user_documents SET is_legit = 1 WHERE application_id = ?")) {
                        ps.setInt(1, appId);
                        ps.executeUpdate();
                    }

                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE users SET account_status = 'Active', is_verified = 1 WHERE user_id = ?")) {
                        ps.setInt(1, userId);
                        ps.executeUpdate();
                    }

                    if ("Premium".equals(reqType)) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT OR IGNORE INTO savings_accounts (user_id, current_balance) VALUES (?, 0.0)")) {
                            ps.setInt(1, userId);
                            ps.executeUpdate();
                        }
                    }

                    sendNotification(conn, userId, "Email", "Registration Approved",
                            "Your registration is verified and active.");
                    logAdmin(conn, adminId, "REGISTRATION_APPROVED", "registration_applications", appId, "BIR, HR, and Documents verified");
                } else {
                    // Reject & schedule automatic deletion after 30 days
                    try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE registration_applications
                        SET status = 'Rejected', tin_verified_bir = ?, company_verified_hr = ?,
                            reviewed_by_admin_id = ?, reviewed_at = datetime('now'),
                            rejection_reason = ?, delete_after_date = datetime('now', '+30 days')
                        WHERE application_id = ?
                    """)) {
                        ps.setInt(1, birValid ? 1 : 0);
                        ps.setInt(2, hrValid ? 1 : 0);
                        ps.setInt(3, adminId);
                        ps.setString(4, rejectionReason);
                        ps.setInt(5, appId);
                        ps.executeUpdate();
                    }

                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE users SET account_status = 'Disabled' WHERE user_id = ?")) {
                        ps.setInt(1, userId);
                        ps.executeUpdate();
                    }

                    sendNotification(conn, userId, "Email", "Registration Rejected - Document Verification Failed",
                            "Reason: " + rejectionReason + ". Record will be deleted after 30 days.");
                    logAdmin(conn, adminId, "REGISTRATION_REJECTED", "registration_applications", appId, rejectionReason);
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void blockEmail(String email, int adminId, String reason) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT OR IGNORE INTO blocked_emails (email, reason, blocked_by_admin_id) VALUES (?, ?, ?)")) {
            ps.setString(1, email);
            ps.setString(2, reason);
            ps.setInt(3, adminId);
            ps.executeUpdate();
        }
    }

    public static void sendNotification(Connection conn, int userId, String channel, String subject, String msg) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO notifications (user_id, channel, subject, message) VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, userId);
            ps.setString(2, channel);
            ps.setString(3, subject);
            ps.setString(4, msg);
            ps.executeUpdate();
        }
    }

    public static void logAdmin(Connection conn, int adminId, String action, String table, int targetId, String remarks) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO admin_activity_logs (admin_id, action_type, target_table, target_id, remarks) VALUES (?, ?, ?, ?, ?)")) {
            ps.setInt(1, adminId);
            ps.setString(2, action);
            ps.setString(3, table);
            ps.setInt(4, targetId);
            ps.setString(5, remarks);
            ps.executeUpdate();
        }
    }
}