# Sprint 01-14 — Procedural language

Submit the entire CREATE statement as one request. The following procedure
returns the count and the sum of the integers from 1 through n.

~~~sql
CREATE PROCEDURE accumulate(IN n INT, OUT total INT)
BEGIN
    DECLARE i INT DEFAULT 0;
    SET total = 0;
    IF n < 0 THEN
        SIGNAL 'Expected a nonnegative count';
    ELSE
        WHILE i < n DO
            SET i = i + 1;
            SET total = total + i;
        END WHILE;
    END IF;
    RETURN i;
END;

CALL accumulate(4);
CALL accumulate(n => 4);
DESCRIBE PROCEDURE accumulate;
~~~

Both calls yield one row with return_value = 4 and total = 10.
CALL takes only IN arguments. Omitting a parameter mode means IN.
IN parameters are read-only. OUT values start as NULL and appear in declaration
order after the optional return_value. RETURN exits all nested blocks immediately.
Without RETURN or OUT, the existing last query result or affected row count is preserved.

## Statements and errors

- Declare typed locals at procedure scope before use. An initializer can use
  DEFAULT or =. Locals and outputs are isolated per call.
- Use bare names or :name in expressions. Use :name in SQL statements
  such as INSERT INTO logs (amount) VALUES (:total). Quoted text stays literal.
- Expressions support INT arithmetic (+, -, *, /, %), integer ordering,
  equality, parentheses, BOOLEAN conditions, AND, OR, strings and NULL.
  Equality compares values directly, including NULL. Division truncates toward zero.
- End statements inside blocks with a semicolon. ELSE is optional.
- TRY catches execution errors such as SIGNAL, invalid assignments, arithmetic
  errors and SQL failures. It does not undo earlier writes. Use transactions
  when atomicity is required. Syntax and dependency checks cover both branches
  before execution. The limit of 100,000 loop iterations per call applies
  across all loops and cannot be suppressed by a local handler.

~~~sql
CREATE PROCEDURE safe_divide(IN divisor INT, OUT answer INT)
BEGIN
    TRY
        SET answer = 12 / divisor;
    CATCH
        SET answer = -1;
    END TRY;
END;
~~~

## Recovery

Catalog format 2 stores each parameter mode. Format 1 loads with all parameters
treated as IN. Saving writes format 2, which older builds cannot read.
DESCRIBE PROCEDURE appends parameter_mode to the existing columns.
Run the focused tests with `mvn "-Dtest=*Procedure*" test`.
