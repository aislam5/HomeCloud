-- Keep Unicode letters, including right-to-left text, while rejecting the
-- Unicode White_Space-only names and the explicit Bidi_Control characters.
ALTER TABLE folders
    ADD CONSTRAINT folders_visible_name CHECK (
        name !~ U&'^[\0009-\000D\0020\0085\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]*$'
        AND name !~ U&'[\061C\200E\200F\202A-\202E\2066-\2069]'
    );

ALTER TABLE files
    ALTER COLUMN storage_key TYPE VARCHAR(255) COLLATE "C",
    ADD CONSTRAINT files_visible_name CHECK (
        name !~ U&'^[\0009-\000D\0020\0085\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]*$'
        AND name !~ U&'[\061C\200E\200F\202A-\202E\2066-\2069]'
    ),
    ADD CONSTRAINT files_mime_type_present CHECK (
        mime_type COLLATE "C" !~ U&'^[\0009-\000D\0020\0085\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]*$'
        AND position(chr(13) IN mime_type) = 0
        AND position(chr(10) IN mime_type) = 0
    );
