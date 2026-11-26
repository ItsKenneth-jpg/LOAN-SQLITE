PRAGMA foreign_keys = ON;

-- ============================================================================
-- 1. BLOCKED EMAILS & USERS (Sections 2.1, 2.2, 2.3, 3.2, 3.3)
-- ============================================================================

CREATE TABLE IF NOT EXISTS blocked_emails (
                                              block_id            INTEGER PRIMARY KEY AUTOINCREMENT,
                                              email               TEXT NOT NULL UNIQUE COLLATE NOCASE,
                                              reason              TEXT NOT NULL,
                                              blocked_by_admin_id INTEGER,
                                              blocked_at          TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS users (
                                     user_id             INTEGER PRIMARY KEY AUTOINCREMENT,
                                     username            TEXT NOT NULL UNIQUE CHECK (length(username) >= 6),
                                     email               TEXT NOT NULL UNIQUE COLLATE NOCASE,
                                     password_hash       TEXT NOT NULL,
                                     account_type        TEXT NOT NULL CHECK (account_type IN ('Basic', 'Premium')),
                                     account_status      TEXT NOT NULL DEFAULT 'Pending'
                                         CHECK (account_status IN ('Pending', 'Active', 'Disabled')),
                                     is_verified         INTEGER NOT NULL DEFAULT 0 CHECK (is_verified IN (0, 1)),
                                     full_name           TEXT NOT NULL,
                                     address             TEXT NOT NULL,
                                     gender              TEXT,
                                     birthday            TEXT NOT NULL, -- YYYY-MM-DD (Age calculated dynamically)
                                     contact_number      TEXT NOT NULL CHECK (
                                         contact_number GLOB '09[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]'
                                             OR contact_number GLOB '+639[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]'
                                         ),
                                     tin_number          TEXT NOT NULL,
                                     max_loan_limit      REAL NOT NULL DEFAULT 10000.00 CHECK (max_loan_limit <= 50000.00),
                                     max_payable_months  INTEGER NOT NULL DEFAULT 12 CHECK (max_payable_months <= 32),
                                     created_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                     updated_at          TEXT NOT NULL DEFAULT (datetime('now'))
);

-- ============================================================================
-- 2. ADMINISTRATORS & NOTIFICATIONS (Sections 3.1 - 3.5)
-- ============================================================================

CREATE TABLE IF NOT EXISTS administrators (
                                              admin_id            INTEGER PRIMARY KEY AUTOINCREMENT,
                                              username            TEXT NOT NULL UNIQUE CHECK (length(username) >= 6),
                                              email               TEXT NOT NULL UNIQUE COLLATE NOCASE,
                                              password_hash       TEXT NOT NULL,
                                              full_name           TEXT NOT NULL,
                                              role_title          TEXT NOT NULL DEFAULT 'Administrator',
                                              is_active           INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
                                              created_at          TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE IF NOT EXISTS notifications (
                                             notification_id     INTEGER PRIMARY KEY AUTOINCREMENT,
                                             user_id             INTEGER NOT NULL,
                                             channel             TEXT NOT NULL CHECK (channel IN ('In-App', 'Email')),
                                             subject             TEXT NOT NULL,
                                             message             TEXT NOT NULL,
                                             is_read             INTEGER NOT NULL DEFAULT 0 CHECK (is_read IN (0, 1)),
                                             sent_at             TEXT NOT NULL DEFAULT (datetime('now')),
                                             FOREIGN KEY (user_id) REFERENCES users(user_id)
);

CREATE TABLE IF NOT EXISTS admin_activity_logs (
                                                   activity_id         INTEGER PRIMARY KEY AUTOINCREMENT,
                                                   admin_id            INTEGER NOT NULL,
                                                   action_type         TEXT NOT NULL CHECK (action_type IN (
                                                                                                            'REGISTRATION_APPROVED',
                                                                                                            'REGISTRATION_REJECTED',
                                                                                                            'EMAIL_BLOCKED',
                                                                                                            'USER_UPDATED',
                                                                                                            'LOAN_APPROVED',
                                                                                                            'LOAN_REJECTED',
                                                                                                            'WITHDRAWAL_APPROVED',
                                                                                                            'WITHDRAWAL_REJECTED',
                                                                                                            'MONEY_BACK_DISTRIBUTED',
                                                                                                            'CRON_MAINTENANCE'
                                                       )),
                                                   target_table        TEXT NOT NULL,
                                                   target_id           INTEGER NOT NULL,
                                                   remarks             TEXT,
                                                   created_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                                   FOREIGN KEY (admin_id) REFERENCES administrators(admin_id)
);

-- ============================================================================
-- 3. REGISTRATION & VERIFICATION (Sections 2.2, 3.3)
-- ============================================================================

CREATE TABLE IF NOT EXISTS registration_applications (
                                                         application_id       INTEGER PRIMARY KEY AUTOINCREMENT,
                                                         user_id              INTEGER NOT NULL UNIQUE,
                                                         requested_type       TEXT NOT NULL CHECK (requested_type IN ('Basic', 'Premium')),
                                                         status               TEXT NOT NULL DEFAULT 'Pending'
                                                             CHECK (status IN ('Pending', 'Approved', 'Rejected')),
                                                         tin_verified_bir     INTEGER NOT NULL DEFAULT 0 CHECK (tin_verified_bir IN (0, 1)),
                                                         company_verified_hr  INTEGER NOT NULL DEFAULT 0 CHECK (company_verified_hr IN (0, 1)),
                                                         submitted_at         TEXT NOT NULL DEFAULT (datetime('now')),
                                                         reviewed_by_admin_id INTEGER,
                                                         reviewed_at          TEXT,
                                                         rejection_reason     TEXT,
                                                         delete_after_date    TEXT, -- Set to +30 days when Rejected
                                                         FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
                                                         FOREIGN KEY (reviewed_by_admin_id) REFERENCES administrators(admin_id)
);

CREATE TABLE IF NOT EXISTS bank_details (
                                            bank_detail_id      INTEGER PRIMARY KEY AUTOINCREMENT,
                                            user_id             INTEGER NOT NULL UNIQUE,
                                            bank_name           TEXT NOT NULL,
                                            bank_account_number TEXT NOT NULL,
                                            card_holder_name    TEXT NOT NULL,
                                            is_verified         INTEGER NOT NULL DEFAULT 0 CHECK (is_verified IN (0, 1)),
                                            FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS employment_details (
                                                  employment_id       INTEGER PRIMARY KEY AUTOINCREMENT,
                                                  user_id             INTEGER NOT NULL UNIQUE,
                                                  company_name        TEXT NOT NULL,
                                                  company_address     TEXT NOT NULL,
                                                  company_hr_phone    TEXT NOT NULL,
                                                  position            TEXT NOT NULL,
                                                  monthly_earnings    REAL NOT NULL CHECK (monthly_earnings >= 0),
                                                  FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS user_documents (
                                              document_id         INTEGER PRIMARY KEY AUTOINCREMENT,
                                              application_id      INTEGER NOT NULL,
                                              document_type       TEXT NOT NULL CHECK (document_type IN (
                                                                                                         'Proof of Billing',
                                                                                                         'Valid ID Primary',
                                                                                                         'COE'
                                                  )),
                                              file_path           TEXT NOT NULL,
                                              is_legit            INTEGER NOT NULL DEFAULT 0 CHECK (is_legit IN (0, 1)),
                                              uploaded_at         TEXT NOT NULL DEFAULT (datetime('now')),
                                              FOREIGN KEY (application_id) REFERENCES registration_applications(application_id) ON DELETE CASCADE,
                                              UNIQUE (application_id, document_type)
);

-- ============================================================================
-- 4. SAVINGS MANAGEMENT & TRANSACTIONS (Sections 2.5, 3.4, 3.5)
-- ============================================================================

CREATE TABLE IF NOT EXISTS savings_accounts (
                                                savings_id          INTEGER PRIMARY KEY AUTOINCREMENT,
                                                user_id             INTEGER NOT NULL UNIQUE,
                                                current_balance     REAL NOT NULL DEFAULT 0.00 CHECK (current_balance >= 0 AND current_balance <= 100000.00),
                                                zero_balance_since  TEXT, -- Tracks 3-month zero-balance downgrade rule
                                                updated_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                                FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS savings_transactions (
                                                    no                  INTEGER PRIMARY KEY AUTOINCREMENT, -- Auto-incremented No.
                                                    transaction_id      TEXT NOT NULL UNIQUE,              -- Random unique ID
                                                    savings_id          INTEGER NOT NULL,
                                                    user_id             INTEGER NOT NULL,
                                                    category            TEXT NOT NULL CHECK (category IN ('Deposit', 'Withdrawal', 'Money Back')),
                                                    amount              REAL NOT NULL CHECK (amount > 0),
                                                    status              TEXT NOT NULL DEFAULT 'Pending'
                                                        CHECK (status IN ('Pending', 'Failed', 'Rejected', 'Completed')),
                                                    reviewed_by_admin_id INTEGER,
                                                    admin_remarks       TEXT,
                                                    created_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                                    processed_at        TEXT,
                                                    FOREIGN KEY (savings_id) REFERENCES savings_accounts(savings_id),
                                                    FOREIGN KEY (user_id) REFERENCES users(user_id),
                                                    FOREIGN KEY (reviewed_by_admin_id) REFERENCES administrators(admin_id)
);

-- ============================================================================
-- 5. LOAN MANAGEMENT & TRANSACTIONS (Sections 2.6, 3.4)
-- ============================================================================

CREATE TABLE IF NOT EXISTS loans (
                                     loan_id             INTEGER PRIMARY KEY AUTOINCREMENT,
                                     user_id             INTEGER NOT NULL,
                                     loaned_amount       REAL NOT NULL CHECK (
                                         loaned_amount >= 5000.00
                                             AND loaned_amount <= 50000.00
                                             AND CAST(loaned_amount AS INTEGER) % 1000 = 0
                                         ),
                                     received_amount     REAL NOT NULL CHECK (received_amount >= 0),
                                     interest_rate       REAL NOT NULL DEFAULT 3.00, -- 3% monthly interest
                                     payable_months      INTEGER NOT NULL CHECK (payable_months > 0 AND payable_months <= 32),
                                     status              TEXT NOT NULL DEFAULT 'Pending'
                                         CHECK (status IN ('Pending', 'Approved', 'Rejected', 'Active', 'Completed', 'Overdue')),
                                     reviewed_by_admin_id INTEGER,
                                     rejection_reason    TEXT,
                                     applied_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                     released_at         TEXT,
                                     FOREIGN KEY (user_id) REFERENCES users(user_id),
                                     FOREIGN KEY (reviewed_by_admin_id) REFERENCES administrators(admin_id)
);

CREATE TABLE IF NOT EXISTS loan_transactions (
                                                 no                  INTEGER PRIMARY KEY AUTOINCREMENT, -- Auto-incremented No.
                                                 transaction_id      TEXT NOT NULL UNIQUE,              -- Auto-generated unique ID
                                                 loan_id             INTEGER,
                                                 user_id             INTEGER NOT NULL,
                                                 transaction_type    TEXT NOT NULL CHECK (transaction_type IN (
                                                                                                               'Loan Request',
                                                                                                               'Loan Disbursement',
                                                                                                               'Loan Payment',
                                                                                                               'Limit Increase',
                                                                                                               'Term Increase',
                                                                                                               'Rejection Note'
                                                     )),
                                                 amount              REAL NOT NULL DEFAULT 0,
                                                 payable_months      INTEGER,
                                                 status              TEXT NOT NULL DEFAULT 'Pending'
                                                     CHECK (status IN ('Pending', 'Approved', 'Rejected', 'Completed')),
                                                 remarks             TEXT,
                                                 created_at          TEXT NOT NULL DEFAULT (datetime('now')),
                                                 FOREIGN KEY (loan_id) REFERENCES loans(loan_id),
                                                 FOREIGN KEY (user_id) REFERENCES users(user_id)
);

-- ============================================================================
-- 6. BILLING MANAGEMENT & HISTORY (Section 2.6 - Billing)
-- ============================================================================

CREATE TABLE IF NOT EXISTS billing_statements (
                                                  billing_id          INTEGER PRIMARY KEY AUTOINCREMENT,
                                                  loan_id             INTEGER NOT NULL,
                                                  user_id             INTEGER NOT NULL,
                                                  billing_year        INTEGER NOT NULL,
                                                  billing_month       INTEGER NOT NULL CHECK (billing_month BETWEEN 1 AND 12),
                                                  installment_no      INTEGER NOT NULL,
                                                  date_generated      TEXT NOT NULL DEFAULT (date('now')),
                                                  due_date            TEXT NOT NULL, -- date_generated + 28 days
                                                  principal_due       REAL NOT NULL, -- Amount to pay for this month (without interest)
                                                  interest_amount     REAL NOT NULL, -- 3%
                                                  penalty_amount      REAL NOT NULL DEFAULT 0.00, -- 2% if overdue
                                                  total_due           REAL NOT NULL,
                                                  status              TEXT NOT NULL DEFAULT 'Pending'
                                                      CHECK (status IN ('Pending', 'Completed', 'Overdue')),
                                                  paid_at             TEXT,
                                                  FOREIGN KEY (loan_id) REFERENCES loans(loan_id),
                                                  FOREIGN KEY (user_id) REFERENCES users(user_id)
);

-- ============================================================================
-- 7. COMPANY EARNINGS & MONEY BACK (Sections 2.4, 3.1)
-- ============================================================================

CREATE TABLE IF NOT EXISTS company_annual_earnings (
                                                       earning_id          INTEGER PRIMARY KEY AUTOINCREMENT,
                                                       fiscal_year         INTEGER NOT NULL UNIQUE,
                                                       total_annual_income REAL NOT NULL CHECK (total_annual_income >= 0),
                                                       money_back_pool_2pct REAL NOT NULL CHECK (money_back_pool_2pct >= 0),
                                                       premium_user_count  INTEGER NOT NULL DEFAULT 0,
                                                       amount_per_premium  REAL NOT NULL DEFAULT 0,
                                                       distributed_at      TEXT,
                                                       distributed_by_admin INTEGER,
                                                       FOREIGN KEY (distributed_by_admin) REFERENCES administrators(admin_id)
);