-- A rate-limit window with limit 0 was read as "quota used up" (QuotaHeaders): Brave reports "0 of 0" on plans
-- without a request quota while answering normally. Such services were left out until the month ended.
UPDATE ai_provider_usage
   SET quota_limit = NULL, quota_remaining = NULL, quota_window_s = NULL, quota_reset_at = NULL,
       exhausted_until = CASE WHEN exhausted_reason LIKE 'quota of 0 %' THEN NULL ELSE exhausted_until END,
       exhausted_reason = CASE WHEN exhausted_reason LIKE 'quota of 0 %' THEN NULL ELSE exhausted_reason END
 WHERE quota_limit = 0;
