-- 网关对每次调用都按 access_key 查询用户（UserAuthServiceImpl#getAuthByAccessKey），
-- 该列没有索引，查询随用户表线性变慢，直接拖长验签耗时
CREATE INDEX IF NOT EXISTS idx_user_access_key
    ON api_gateway.user (access_key);
