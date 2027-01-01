-- Which timetable is loaded, so an unchanged one isn't imported again after a restart. One row at most.
CREATE TABLE timetable_import (
    only_row    boolean     PRIMARY KEY DEFAULT true CHECK (only_row),
    fingerprint text        NOT NULL,  -- see TimetableService
    imported_at timestamptz NOT NULL
);
