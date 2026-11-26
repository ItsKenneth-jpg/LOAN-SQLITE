package com.scc.dao;

import com.scc.util.ValidationUtil;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class SavingsServiceDao {

    public void depositSavings(int userId, double amount) throws SQLException {
        if (amount < 100.0 || amount > 1000.0) {
            throw new IllegalArgumentException("Deposit must be between 100 and 1,000 per transaction.");
        }
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int savingsId = verifyPremiumAndGetSavingsId(conn, userId);
                double currentBal = getSavingsBalance(conn, savingsId);
                if (currentBal + amount > 100000.0) {
                    throw new SQLException("Maximum savings limit of 100,000 exceeded.");
                }

                String txId = ValidationUtil.generateRandomTransactionId("SAV");
                try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO savings_transactions (transaction_id, savings_id, user_id, category, amount, status, processed_at)
                    VALUES (?, ?, ?, 'Deposit', ?, 'Completed', datetime('now'))
                """)) {
                    ps.setString(1, txId);
                    ps.setInt(2, savingsId);
                    ps.setInt(3, userId);
                    ps.setDouble(4, amount);
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE savings_accounts
                    SET current_balance = current_balance + ?, zero_balance_since = NULL, updated_at = datetime('now')
                    WHERE savings_id = ?
                """)) {
                    ps.setDouble(1, amount);
                    ps.setInt(2, savingsId);
                    ps.executeUpdate();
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

    public String requestWithdrawal(int userId, double amount) throws SQLException {
        if (amount < 500.0 || amount > 5000.0) {
            throw new IllegalArgumentException("Withdrawal must be at least 500 and at most 5,000 per day.");
        }
        try (Connection conn = DatabaseConnection.getConnection()) {
            int savingsId = verifyPremiumAndGetSavingsId(conn, userId);
            double balance = getSavingsBalance(conn, savingsId);
            if (amount > balance) {
                throw new SQLException("Insufficient savings balance.");
            }

            // Check max 5 withdrawals/day and max 5,000/day
            try (PreparedStatement chk = conn.prepareStatement("""
                SELECT COUNT(*) AS cnt, COALESCE(SUM(amount), 0) AS total_today
                FROM savings_transactions
                WHERE user_id = ? AND category = 'Withdrawal'
                  AND status IN ('Pending', 'Completed')
                  AND date(created_at) = date('now')
            """)) {
                chk.setInt(1, userId);
                ResultSet rs = chk.executeQuery();
                if (rs.next()) {
                    if (rs.getInt("cnt") >= 5) {
                        throw new SQLException("Daily withdrawal limit reached (Max 5 withdrawals per day).");
                    }
                    if (rs.getDouble("total_today") + amount > 5000.0) {
                        throw new SQLException("Daily withdrawal amount limit reached (Max 5,000 per day).");
                    }
                }
            }

            String txId = ValidationUtil.generateRandomTransactionId("WDR");
            try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO savings_transactions (transaction_id, savings_id, user_id, category, amount, status)
                VALUES (?, ?, ?, 'Withdrawal', ?, 'Pending')
            """)) {
                ps.setString(1, txId);
                ps.setInt(2, savingsId);
                ps.setInt(3, userId);
                ps.setDouble(4, amount);
                ps.executeUpdate();
            }
            return txId;
        }
    }

    public void adminReviewWithdrawal(int txNo, int adminId, boolean approve, String remarks) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int savingsId, userId;
                double amount;
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT savings_id, user_id, amount FROM savings_transactions WHERE no = ? AND category = 'Withdrawal' AND status = 'Pending'")) {
                    q.setInt(1, txNo);
                    ResultSet rs = q.executeQuery();
                    if (!rs.next()) throw new SQLException("Pending withdrawal not found.");
                    savingsId = rs.getInt("savings_id");
                    userId = rs.getInt("user_id");
                    amount = rs.getDouble("amount");
                }

                double balance = getSavingsBalance(conn, savingsId);
                if (approve && balance >= amount) {
                    double newBal = balance - amount;
                    try (PreparedStatement upd = conn.prepareStatement("""
                        UPDATE savings_accounts
                        SET current_balance = ?,
                            zero_balance_since = CASE WHEN ? = 0 THEN COALESCE(zero_balance_since, datetime('now')) ELSE NULL END,
                            updated_at = datetime('now')
                        WHERE savings_id = ?
                    """)) {
                        upd.setDouble(1, newBal);
                        upd.setDouble(2, newBal);
                        upd.setInt(3, savingsId);
                        upd.executeUpdate();
                    }

                    try (PreparedStatement updTx = conn.prepareStatement("""
                        UPDATE savings_transactions
                        SET status = 'Completed', reviewed_by_admin_id = ?, admin_remarks = ?, processed_at = datetime('now')
                        WHERE no = ?
                    """)) {
                        updTx.setInt(1, adminId);
                        updTx.setString(2, remarks);
                        updTx.setInt(3, txNo);
                        updTx.executeUpdate();
                    }

                    RegistrationServiceDao.sendNotification(conn, userId, "In-App", "Withdrawal Approved",
                            "Your withdrawal request is approved and you will receive the amount within the day.");
                    RegistrationServiceDao.logAdmin(conn, adminId, "WITHDRAWAL_APPROVED", "savings_transactions", txNo, remarks);
                } else {
                    String reason = !approve ? remarks : "Insufficient savings balance.";
                    try (PreparedStatement updTx = conn.prepareStatement("""
                        UPDATE savings_transactions
                        SET status = 'Rejected', reviewed_by_admin_id = ?, admin_remarks = ?, processed_at = datetime('now')
                        WHERE no = ?
                    """)) {
                        updTx.setInt(1, adminId);
                        updTx.setString(2, reason);
                        updTx.setInt(3, txNo);
                        updTx.executeUpdate();
                    }
                    RegistrationServiceDao.logAdmin(conn, adminId, "WITHDRAWAL_REJECTED", "savings_transactions", txNo, reason);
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

    public void distributeAnnualMoneyBack(int fiscalYear, double totalAnnualIncome, int adminId) throws SQLException {
        double pool = totalAnnualIncome * 0.02; // 2% of annual company income
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                List<int[]> premiumUsers = new ArrayList<>();
                try (PreparedStatement q = conn.prepareStatement("""
                    SELECT u.user_id, sa.savings_id
                    FROM users u
                    JOIN savings_accounts sa ON u.user_id = sa.user_id
                    WHERE u.account_type = 'Premium' AND u.account_status = 'Active'
                """)) {
                    ResultSet rs = q.executeQuery();
                    while (rs.next()) {
                        premiumUsers.add(new int[]{rs.getInt("user_id"), rs.getInt("savings_id")});
                    }
                }

                int count = premiumUsers.size();
                double share = count > 0 ? Math.round((pool / count) * 100.0) / 100.0 : 0.0;

                try (PreparedStatement ins = conn.prepareStatement("""
                    INSERT INTO company_annual_earnings (fiscal_year, total_annual_income, money_back_pool_2pct,
                                                         premium_user_count, amount_per_premium, distributed_at, distributed_by_admin)
                    VALUES (?, ?, ?, ?, ?, datetime('now'), ?)
                """)) {
                    ins.setInt(1, fiscalYear);
                    ins.setDouble(2, totalAnnualIncome);
                    ins.setDouble(3, pool);
                    ins.setInt(4, count);
                    ins.setDouble(5, share);
                    ins.setInt(6, adminId);
                    ins.executeUpdate();
                }

                for (int[] u : premiumUsers) {
                    if (share <= 0) continue;
                    String txId = ValidationUtil.generateRandomTransactionId("MBK");
                    try (PreparedStatement tx = conn.prepareStatement("""
                        INSERT INTO savings_transactions (transaction_id, savings_id, user_id, category, amount, status, processed_at)
                        VALUES (?, ?, ?, 'Money Back', ?, 'Completed', datetime('now'))
                    """)) {
                        tx.setString(1, txId);
                        tx.setInt(2, u[1]);
                        tx.setInt(3, u[0]);
                        tx.setDouble(4, share);
                        tx.executeUpdate();
                    }
                    try (PreparedStatement upd = conn.prepareStatement("""
                        UPDATE savings_accounts
                        SET current_balance = MIN(100000.0, current_balance + ?), zero_balance_since = NULL
                        WHERE savings_id = ?
                    """)) {
                        upd.setDouble(1, share);
                        upd.setInt(2, u[1]);
                        upd.executeUpdate();
                    }
                }

                RegistrationServiceDao.logAdmin(conn, adminId, "MONEY_BACK_DISTRIBUTED", "company_annual_earnings", fiscalYear,
                        "2% pool=" + pool + " split across " + count + " Premium members");
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    // Can be called on login/session start without needing an external OS cron job
    public void runSessionMaintenanceChecks() throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection()) {
            // 1. Downgrade Premium to Basic if savings == 0 for 3+ months
            try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE users
                SET account_type = 'Basic', updated_at = datetime('now')
                WHERE account_type = 'Premium'
                  AND user_id IN (
                      SELECT user_id FROM savings_accounts
                      WHERE current_balance = 0
                        AND zero_balance_since IS NOT NULL
                        AND zero_balance_since <= datetime('now', '-3 months')
                  )
            """)) {
                ps.executeUpdate();
            }

            // 2. Apply 2% penalty to overdue bills & disable accounts past interim period
            try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE billing_statements
                SET penalty_amount = ROUND(principal_due * 0.02, 2),
                    total_due = ROUND(principal_due + interest_amount + (principal_due * 0.02), 2),
                    status = 'Overdue'
                WHERE status = 'Pending' AND date(due_date) < date('now')
            """)) {
                ps.executeUpdate();
            }

            // 3. Delete rejected registrations older than 30 days
            try (PreparedStatement ps = conn.prepareStatement("""
                DELETE FROM users
                WHERE user_id IN (
                    SELECT user_id FROM registration_applications
                    WHERE status = 'Rejected' AND delete_after_date <= datetime('now')
                )
            """)) {
                ps.executeUpdate();
            }
        }
    }

    private int verifyPremiumAndGetSavingsId(Connection conn, int userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
            SELECT u.account_type, u.account_status, sa.savings_id
            FROM users u
            LEFT JOIN savings_accounts sa ON u.user_id = sa.user_id
            WHERE u.user_id = ?
        """)) {
            ps.setInt(1, userId);
            ResultSet rs = ps.executeQuery();
            if (!rs.next()) throw new SQLException("User not found.");
            if (!"Active".equals(rs.getString("account_status"))) {
                throw new SQLException("Account must be Active.");
            }
            if (!"Premium".equals(rs.getString("account_type"))) {
                throw new SQLException("Basic accounts can only do Loans (Premium required for Savings).");
            }
            return rs.getInt("savings_id");
        }
    }

    private double getSavingsBalance(Connection conn, int savingsId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT current_balance FROM savings_accounts WHERE savings_id = ?")) {
            ps.setInt(1, savingsId);
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getDouble("current_balance") : 0.0;
        }
    }
}