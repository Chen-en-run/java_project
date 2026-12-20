-- Apply to an empty, dedicated schema using an administrator account.
CREATE TABLE state_revision (
    singleton TINYINT PRIMARY KEY CHECK (singleton = 1),
    revision BIGINT NOT NULL CHECK (revision >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE fish (
    sort_index INT PRIMARY KEY,
    fish_id LONGTEXT NOT NULL,
    name_cn LONGTEXT NOT NULL,
    scientific_name LONGTEXT NOT NULL,
    family LONGTEXT NOT NULL,
    habitat LONGTEXT NOT NULL,
    max_length_cm LONGTEXT,
    source_ref LONGTEXT NOT NULL,
    description LONGTEXT NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE fish_comment (
    sort_index INT PRIMARY KEY,
    fish_index INT NOT NULL,
    comment_id LONGTEXT NOT NULL,
    fish_id LONGTEXT NOT NULL,
    author_name LONGTEXT NOT NULL,
    author_role LONGTEXT NOT NULL,
    created_at LONGTEXT NOT NULL,
    comment_text LONGTEXT NOT NULL,
    FOREIGN KEY (fish_index) REFERENCES fish (sort_index)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE operation_audit (
    sort_index INT PRIMARY KEY,
    created_at LONGTEXT NOT NULL,
    username LONGTEXT NOT NULL,
    action_name LONGTEXT NOT NULL,
    detail LONGTEXT NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE app_account (
    username VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    display_name VARCHAR(80) NOT NULL,
    account_role VARCHAR(10) NOT NULL,
    iterations INT NOT NULL,
    password_salt CHAR(24) CHARACTER SET ascii NOT NULL,
    password_hash CHAR(44) CHARACTER SET ascii NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
