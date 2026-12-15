-- The official postgres image creates POSTGRES_USER as a superuser. The
-- application only needs to own its database and run migrations, so drop the
-- superuser and role-management privileges; CREATEDB stays for restore drills.
ALTER ROLE neolist NOSUPERUSER NOCREATEROLE;
