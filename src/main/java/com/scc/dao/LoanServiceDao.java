package com.scc.dao;

import com.scc.util.ValidationUtil;
import java.sql.*;
import java.time.LocalDate;

public class LoanServiceDao {

    public int applyForLoan(int userId, double amount, int payableMonths) throws SQLException {
        if (amount < 5000.0 || amount > 10000.0 || ((int) amount) % 1000 != 0) {
            throw new IllegalArgumentException("Loan must be between 5,000 and 10,000 in increments of 1,000 only.");
        }

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                double maxLimit;
                int maxMonths;
                try (PreparedStatement uq = conn.prepareStatement(
                        "SELECT account_status, max_loan_limit, max_payable_months FROM users WHERE user_id = ?")) {
                    uq.setInt(1, userId);
                    ResultSet rs = uq.executeQuery();
                    if (!rs.next()) throw new SQLException("User not found.");
                    if (!"Active".equals(rs.getString("account_status"))) {
                        throw new SQLException("Account must be Active to apply for a loan.");
                    }
                    maxLimit = rs.getDouble("max_loan_limit");
                    maxMonths = rs.getInt("max_payable_months");
                }

                if (payableMonths < 1 || payableMonths > maxMonths) {
                    throw new IllegalArgumentException("Payable months must be between 1 and " + maxMonths + ".");
                }

                // Sum existing active/approved/pending loans against user's current max_loan_limit
                try (PreparedStatement lq = conn.prepareStatement("""
                    SELECT COALESCE(SUM(loaned_amount), 0) FROM loans
                    WHERE user_id = ? AND status IN ('Pending', 'Approved', 'Active', 'Overdue')
                """)) {
                    lq.setInt(1, userId);
                    ResultSet rs = lq.executeQuery();
                    if (rs.next() && (rs.getDouble(1) + amount) > maxLimit) {
                        throw new SQLException("Loan exceeds your current account limit of " + maxLimit);
                    }
                }

                int loanId;
                try (PreparedStatement ins = conn.prepareStatement("""
                    INSERT INTO loans (user_id, loaned_amount, received_amount, interest_rate, payable_months, status)
                    VALUES (?, ?, ?, 3.00, ?, 'Pending')
                """, Statement.RETURN_GENERATED_KEYS)) {
                    ins.setInt(1, userId);
                    ins.setDouble(2, amount);
                    ins.setDouble(3, amount);
                    ins.setInt(4, payableMonths);
                    ins.executeUpdate();
                    ResultSet keys = ins.getGeneratedKeys();
                    loanId = keys.next() ? keys.getInt(1) : -1;
                }

                String txId = ValidationUtil.generateRandomTransactionId("LN");
                try (PreparedStatement tx = conn.prepareStatement("""
                    INSERT INTO loan_transactions (transaction_id, loan_id, user_id, transaction_type, amount, payable_months, status, remarks)
                    VALUES (?, ?, ?, 'Loan Request', ?, ?, 'Pending', 'Awaiting admin verification')
                """)) {
                    tx.setString(1, txId);
                    tx.setInt(2, loanId);
                    tx.setInt(3, userId);
                    tx.setDouble(4, amount);
                    tx.setInt(5, payableMonths);
                    tx.executeUpdate();
                }

                conn.commit();
                return loanId;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void adminReviewLoan(int loanId, int adminId, boolean approve, String reason) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int userId, months;
                double amount;
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT user_id, loaned_amount, payable_months FROM loans WHERE loan_id = ? AND status = 'Pending'")) {
                    q.setInt(1, loanId);
                    ResultSet rs = q.executeQuery();
                    if (!rs.next()) throw new SQLException("Pending loan not found.");
                    userId = rs.getInt("user_id");
                    amount = rs.getDouble("loaned_amount");
                    months = rs.getInt("payable_months");
                }

                if (!approve) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                        UPDATE loans SET status = 'Rejected', reviewed_by_admin_id = ?, rejection_reason = ?
                        WHERE loan_id = ?
                    """)) {
                        ps.setInt(1, adminId);
                        ps.setString(2, reason);
                        ps.setInt(3, loanId);
                        ps.executeUpdate();
                    }

                    try (PreparedStatement tx = conn.prepareStatement("""
                        INSERT INTO loan_transactions (transaction_id, loan_id, user_id, transaction_type, amount, status, remarks)
                        VALUES (?, ?, ?, 'Rejection Note', ?, 'Rejected', ?)
                    """)) {
                        tx.setString(1, ValidationUtil.generateRandomTransactionId("LNR"));
                        tx.setInt(2, loanId);
                        tx.setInt(3, userId);
                        tx.setDouble(4, amount);
                        tx.setString(5, reason);
                        tx.executeUpdate();
                    }

                    RegistrationServiceDao.sendNotification(conn, userId, "In-App", "Loan Request Rejected", "Reason: " + reason);
                    RegistrationServiceDao.logAdmin(conn, adminId, "LOAN_REJECTED", "loans", loanId, reason);
                    conn.commit();
                    return;
                }

                // Approve & release funds -> generate billing statements (28-day due cycle, 3% interest)
                try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE loans SET status = 'Active', reviewed_by_admin_id = ?, released_at = datetime('now')
                    WHERE loan_id = ?
                """)) {
                    ps.setInt(1, adminId);
                    ps.setInt(2, loanId);
                    ps.executeUpdate();
                }

                try (PreparedStatement tx = conn.prepareStatement("""
                    INSERT INTO loan_transactions (transaction_id, loan_id, user_id, transaction_type, amount, payable_months, status, remarks)
                    VALUES (?, ?, ?, 'Loan Disbursement', ?, ?, 'Approved', 'Sent via bank transfer')
                """)) {
                    tx.setString(1, ValidationUtil.generateRandomTransactionId("LND"));
                    tx.setInt(2, loanId);
                    tx.setInt(3, userId);
                    tx.setDouble(4, amount);
                    tx.setInt(5, months);
                    tx.executeUpdate();
                }

                double monthlyPrincipal = Math.round((amount / months) * 100.0) / 100.0;
                double monthlyInterest = Math.round((amount * 0.03) * 100.0) / 100.0; // 3% interest
                LocalDate today = LocalDate.now();

                for (int m = 1; m <= months; m++) {
                    LocalDate genDate = today.plusMonths(m - 1);
                    LocalDate dueDate = genDate.plusDays(28); // 28 days after billing summary generated
                    try (PreparedStatement bs = conn.prepareStatement("""
                        INSERT INTO billing_statements (loan_id, user_id, billing_year, billing_month, installment_no,
                                                        date_generated, due_date, principal_due, interest_amount, penalty_amount, total_due, status)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0.0, ?, 'Pending')
                    """)) {
                        bs.setInt(1, loanId);
                        bs.setInt(2, userId);
                        bs.setInt(3, dueDate.getYear());
                        bs.setInt(4, dueDate.getMonthValue());
                        bs.setInt(5, m);
                        bs.setString(6, genDate.toString());
                        bs.setString(7, dueDate.toString());
                        bs.setDouble(8, monthlyPrincipal);
                        bs.setDouble(9, monthlyInterest);
                        bs.setDouble(10, monthlyPrincipal + monthlyInterest);
                        bs.executeUpdate();
                    }
                }

                RegistrationServiceDao.sendNotification(conn, userId, "In-App", "Loan Approved",
                        "Your loan of " + amount + " was approved and transferred to your bank account.");
                RegistrationServiceDao.logAdmin(conn, adminId, "LOAN_APPROVED", "loans", loanId, "Approved and disbursed");
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void payMonthlyBill(int billingId, int userId) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int loanId;
                double totalDue;
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT loan_id, total_due FROM billing_statements WHERE billing_id = ? AND user_id = ? AND status IN ('Pending', 'Overdue')")) {
                    q.setInt(1, billingId);
                    q.setInt(2, userId);
                    ResultSet rs = q.executeQuery();
                    if (!rs.next()) throw new SQLException("Unpaid bill not found.");
                    loanId = rs.getInt("loan_id");
                    totalDue = rs.getDouble("total_due");
                }

                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE billing_statements SET status = 'Completed', paid_at = datetime('now') WHERE billing_id = ?")) {
                    upd.setInt(1, billingId);
                    upd.executeUpdate();
                }

                try (PreparedStatement tx = conn.prepareStatement("""
                    INSERT INTO loan_transactions (transaction_id, loan_id, user_id, transaction_type, amount, status, remarks)
                    VALUES (?, ?, ?, 'Loan Payment', ?, 'Completed', ?)
                """)) {
                    tx.setString(1, ValidationUtil.generateRandomTransactionId("PAY"));
                    tx.setInt(2, loanId);
                    tx.setInt(3, userId);
                    tx.setDouble(4, totalDue);
                    tx.setString(5, "Paid Billing #" + billingId);
                    tx.executeUpdate();
                }

                // Check if all installments for this loan are completed on time (zero Overdue bills)
                try (PreparedStatement chk = conn.prepareStatement("""
                    SELECT
                        SUM(CASE WHEN status != 'Completed' THEN 1 ELSE 0 END) AS remaining,
                        SUM(CASE WHEN penalty_amount > 0 THEN 1 ELSE 0 END) AS late_count
                    FROM billing_statements WHERE loan_id = ?
                """)) {
                    chk.setInt(1, loanId);
                    ResultSet rs = chk.executeQuery();
                    if (rs.next() && rs.getInt("remaining") == 0) {
                        try (PreparedStatement lUpd = conn.prepareStatement(
                                "UPDATE loans SET status = 'Completed' WHERE loan_id = ?")) {
                            lUpd.setInt(1, loanId);
                            lUpd.executeUpdate();
                        }

                        // If every month was paid on time without failure -> +5k limit (max 50k) & +3 mos (max 32)
                        if (rs.getInt("late_count") == 0) {
                            try (PreparedStatement uUpd = conn.prepareStatement("""
                                UPDATE users
                                SET max_loan_limit = MIN(50000.0, max_loan_limit + 5000.0),
                                    max_payable_months = MIN(32, max_payable_months + 3)
                                WHERE user_id = ?
                            """)) {
                                uUpd.setInt(1, userId);
                                uUpd.executeUpdate();
                            }

                            try (PreparedStatement incTx = conn.prepareStatement("""
                                INSERT INTO loan_transactions (transaction_id, loan_id, user_id, transaction_type, amount, payable_months, status, remarks)
                                SELECT ?, ?, user_id, 'Limit Increase', max_loan_limit, max_payable_months, 'Approved',
                                       'Auto-increased limit (+5k) and term (+3 mos) for on-time completion'
                                FROM users WHERE user_id = ?
                            """)) {
                                incTx.setString(1, ValidationUtil.generateRandomTransactionId("INC"));
                                incTx.setInt(2, loanId);
                                incTx.setInt(3, userId);
                                incTx.executeUpdate();
                            }
                        }
                    }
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
}