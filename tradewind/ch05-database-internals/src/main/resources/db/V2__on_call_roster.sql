-- Teaching table for write skew (Day 23): invariant = at least one doctor stays on call.
CREATE TABLE doctor_oncall (
    name    text    PRIMARY KEY,
    on_call boolean NOT NULL
);
