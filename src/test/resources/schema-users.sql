CREATE TABLE users (
    user_id VARCHAR(100) PRIMARY KEY,
    user_name VARCHAR(200) NOT NULL,
    email VARCHAR(200),
    status VARCHAR(50),
    created_at TIMESTAMP
);
