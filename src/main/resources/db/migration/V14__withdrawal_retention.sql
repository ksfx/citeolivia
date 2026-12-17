-- Withdrawal consequences (P8): the account is deleted after 30 days; the evidence records when.
-- Evidence is kept until the end of the third calendar year after receipt (WithdrawalRetention).
ALTER TABLE contract_withdrawal ADD COLUMN account_deleted_at TIMESTAMPTZ;
