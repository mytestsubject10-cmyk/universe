--
-- PostgreSQL database dump
--

\restrict taLuf8jC8oRGvqwOlznoXgs40tBsy1zuL5arcuDayXUSkRhdsgYLvra3CbkRe4g

-- Dumped from database version 18.3
-- Dumped by pg_dump version 18.3

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: uni_sys; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA uni_sys;


--
-- Name: btree_gist; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;


--
-- Name: EXTENSION btree_gist; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION btree_gist IS 'support for indexing common datatypes in GiST';


--
-- Name: academic_rank_enum; Type: TYPE; Schema: uni_sys; Owner: -
--

CREATE TYPE uni_sys.academic_rank_enum AS ENUM (
    'PERMANENT',
    'ADJUNCT'
);


--
-- Name: resource_type_enum; Type: TYPE; Schema: uni_sys; Owner: -
--

CREATE TYPE uni_sys.resource_type_enum AS ENUM (
    'PDF',
    'VIDEO',
    'EXTERNAL_LINK',
    'DOCUMENT',
    'LINK',
    'ASSIGNMENT',
    'QUIZ',
    'OTHER'
);


--
-- Name: session_type_enum; Type: TYPE; Schema: uni_sys; Owner: -
--

CREATE TYPE uni_sys.session_type_enum AS ENUM (
    'LECTURE',
    'TUTORIAL',
    'PRACTICAL'
);


--
-- Name: user_role_enum; Type: TYPE; Schema: uni_sys; Owner: -
--

CREATE TYPE uni_sys.user_role_enum AS ENUM (
    'ADMIN',
    'TEACHER',
    'STUDENT',
    'DEVELOPER'
);


--
-- Name: visibility_level_enum; Type: TYPE; Schema: uni_sys; Owner: -
--

CREATE TYPE uni_sys.visibility_level_enum AS ENUM (
    'PUBLIC',
    'STUDENTS_ONLY',
    'TEACHERS_ONLY',
    'DELEGATES_ONLY',
    'ADMIN_ONLY',
    'DEVELOPERS_ONLY'
);


--
-- Name: fn_auto_grade(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_auto_grade() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_effective_exam numeric;
    v_absences       integer;
    v_presence       numeric;
BEGIN
    v_effective_exam := GREATEST(
        COALESCE(NEW.final_exam_mark,    0),
        COALESCE(NEW.oral_rattrapage,    0),
        COALESCE(NEW.written_rattrapage, 0)
    );

    v_absences := uni_sys.fn_count_absences(
        NEW.student_id, NEW.module_id, NEW.year_id, NEW.semester);
    v_presence := uni_sys.fn_presence_mark(v_absences);

    NEW.final_mark := uni_sys.fn_calculate_final_mark(
        NEW.assiduity_mark,   -- TD / CC assignment mark
        NEW.midterm_mark,
        v_effective_exam,
        v_presence
    );

    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;


--
-- Name: fn_calculate_complex_assiduity(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_calculate_complex_assiduity() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_student_id INTEGER;
    v_module_id INTEGER;
    v_presence_points NUMERIC(4,2);
    v_assignment_points NUMERIC(4,2);
    v_absence_count INTEGER;
BEGIN
    -- Determine which student and module we are updating
    IF TG_TABLE_NAME = 'attendance' THEN
        v_student_id := NEW.student_id;
        SELECT module_id INTO v_module_id FROM uni_sys.activity_sessions WHERE session_id = NEW.session_id;
    ELSIF TG_TABLE_NAME = 'submission_participants' THEN
        v_student_id := NEW.student_id;
        SELECT module_id INTO v_module_id FROM uni_sys.assignments a 
        JOIN uni_sys.assignment_submissions s ON a.assignment_id = s.assignment_id 
        WHERE s.submission_id = NEW.submission_id;
    END IF;

    -- 1. Calculate Presence Points (Max 4, Min 0)
    -- Only count absences for TD and TP sessions
    SELECT COUNT(*) INTO v_absence_count
    FROM uni_sys.attendance att
    JOIN uni_sys.activity_sessions sess ON att.session_id = sess.session_id
    WHERE att.student_id = v_student_id 
      AND sess.module_id = v_module_id
      AND att.status = 'ABSENT'
      AND sess.session_type IN ('TD', 'TP');

    v_presence_points := GREATEST(0, 4 - v_absence_count);

    -- 2. Calculate Assignment Points (Summed, scaled to 16)
    -- Logic: Sum all grades the student received (as a participant) for this module
    SELECT COALESCE(SUM(sub.grade_out_of_16), 0) INTO v_assignment_points
    FROM uni_sys.assignment_submissions sub
    JOIN uni_sys.submission_participants part ON sub.submission_id = part.submission_id
    JOIN uni_sys.assignments asn ON sub.assignment_id = asn.assignment_id
    WHERE part.student_id = v_student_id 
      AND asn.module_id = v_module_id;

    -- 3. Update the Main Grades Table
    UPDATE uni_sys.grades
    SET assiduity_grade = LEAST(20, v_presence_points + v_assignment_points)
    WHERE student_id = v_student_id AND module_id = v_module_id;

    RETURN NULL;
END;
$$;


--
-- Name: fn_calculate_final_mark(numeric, numeric, numeric); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_calculate_final_mark(p_td numeric, p_mid numeric, p_exam numeric) RETURNS numeric
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT uni_sys.fn_calculate_final_mark(p_td, p_mid, p_exam, 20::numeric) $$;


--
-- Name: fn_calculate_final_mark(numeric, numeric, numeric, numeric); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_calculate_final_mark(p_td numeric, p_mid numeric, p_exam numeric, p_presence numeric) RETURNS numeric
    LANGUAGE plpgsql IMMUTABLE
    AS $$
DECLARE
    v_cc numeric;
BEGIN
    v_cc := (COALESCE(p_mid,      0) * 0.5)
          + (COALESCE(p_td,       0) * 0.4)
          + (COALESCE(p_presence, 0) * 0.1);

    RETURN ROUND((COALESCE(p_exam, 0) * 0.6) + (v_cc * 0.4), 2);
END;
$$;


--
-- Name: fn_check_room_conflict(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_check_room_conflict() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    conflict_count INTEGER;
BEGIN
    -- Check for any sessions in the same room that overlap with the new time slot
    SELECT COUNT(*) INTO conflict_count
    FROM uni_sys.activity_sessions
    WHERE room_id = NEW.room_id
      -- Exclude the current row if we are doing an UPDATE
      AND session_id != COALESCE(NEW.session_id, -1)
      -- Check for time overlap
      AND (NEW.start_time, NEW.end_time) OVERLAPS (start_time, end_time);

    IF conflict_count > 0 THEN
        RAISE EXCEPTION 'Room % is already booked for this time slot (between % and %)', 
            NEW.room_id, NEW.start_time, NEW.end_time;
    END IF;

    RETURN NEW;
END;
$$;


--
-- Name: fn_check_session_conflict(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_check_session_conflict() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    -- Check Room Conflict in both Sessions AND Timetable
    IF EXISTS (
        SELECT 1 FROM uni_sys.activity_sessions 
        WHERE room_id = NEW.room_id AND session_id != COALESCE(NEW.session_id, -1)
          AND (NEW.start_time, NEW.end_time) OVERLAPS (start_time, end_time)
    ) OR EXISTS (
        -- This part checks the recurring weekly timetable
        SELECT 1 FROM uni_sys.timetable 
        WHERE room_id = NEW.room_id 
          AND day_of_week = TRIM(TO_CHAR(NEW.start_time, 'DAY')) -- Matches "MONDAY", etc.
          AND (NEW.start_time::time, NEW.end_time::time) OVERLAPS (start_time, end_time)
    ) THEN
        RAISE EXCEPTION 'Conflict: Room % is already occupied.', NEW.room_id;
    END IF;

    -- Repeat similar logic for Teacher Conflict if necessary
    RETURN NEW;
END;
$$;


--
-- Name: fn_count_absences(integer, integer, integer, integer); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_count_absences(p_student_id integer, p_module_id integer, p_year_id integer, p_semester integer) RETURNS integer
    LANGUAGE plpgsql STABLE
    AS $$
DECLARE
    v_label  text;
    v_start  integer;   -- start year (e.g. 2025)
    v_from   timestamp;
    v_to     timestamp;
    v_count  integer;
BEGIN
    SELECT label INTO v_label
      FROM uni_sys.academic_years
     WHERE year_id = p_year_id;
    IF v_label IS NULL THEN RETURN 0; END IF;

    -- Parse "YYYY-YYYY" or "YYYY" — fall back to 0 if unparseable.
    BEGIN
        v_start := substring(v_label FROM '^(\d{4})')::integer;
    EXCEPTION WHEN OTHERS THEN
        RETURN 0;
    END;
    IF v_start IS NULL THEN RETURN 0; END IF;

    IF p_semester = 1 THEN
        v_from := make_timestamp(v_start,     9, 1,  0, 0, 0);   -- Sep 1
        v_to   := make_timestamp(v_start + 1, 2, 1,  0, 0, 0);   -- Feb 1
    ELSE
        v_from := make_timestamp(v_start + 1, 2, 1,  0, 0, 0);   -- Feb 1
        v_to   := make_timestamp(v_start + 1, 9, 1,  0, 0, 0);   -- Sep 1
    END IF;

    SELECT COUNT(*) INTO v_count
      FROM uni_sys.attendance a
      JOIN uni_sys.activity_sessions s ON s.session_id = a.session_id
     WHERE a.student_id = p_student_id
       AND s.module_id  = p_module_id
       AND s.start_time >= v_from
       AND s.start_time <  v_to
       -- Spec: "4 absences whether justified or not" — so EXCUSED counts
       -- toward the cap. PENDING_REVIEW also counts pessimistically; if the
       -- review turns it into PRESENT later the next save will recompute.
       AND a.status IN ('ABSENT', 'EXCUSED', 'PENDING_REVIEW');

    RETURN COALESCE(v_count, 0);
END;
$$;


--
-- Name: fn_notify_grade_posted(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_notify_grade_posted() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.final_mark IS NOT NULL THEN
        IF (TG_OP = 'INSERT') OR (OLD.final_mark IS DISTINCT FROM NEW.final_mark) THEN
            INSERT INTO uni_sys.notifications (user_id, title, body, type)
            VALUES (
                NEW.student_id, 
                'Note Publiée',  -- Fixed encoding here!
                'Votre note finale pour le module ' || NEW.module_id || ' est : ' || NEW.final_mark, 
                'GRADE_POSTED'
            );
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: fn_presence_mark(integer); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_presence_mark(p_absences integer) RETURNS numeric
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT CASE WHEN COALESCE(p_absences, 0) > 4 THEN 0::numeric
                                                  ELSE 20::numeric END $$;


--
-- Name: fn_timestamp_and_audit(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.fn_timestamp_and_audit() RETURNS trigger
    LANGUAGE plpgsql
    AS $_$
DECLARE
    v_record_id INTEGER;
    v_user_id   INTEGER;
    v_client_ip VARCHAR(45);
    v_old_json  JSONB;
    v_new_json  JSONB;
    -- keys whose values must never be persisted in audit logs
    v_redacted  TEXT[] := ARRAY['password_hash', 'salt', 'token'];
BEGIN
    NEW.updated_at := CURRENT_TIMESTAMP;

    BEGIN
        v_user_id := current_setting('app.current_user_id', true)::integer;
    EXCEPTION WHEN OTHERS THEN v_user_id := NULL;
    END;

    BEGIN
        v_client_ip := current_setting('app.client_ip', true);
    EXCEPTION WHEN OTHERS THEN v_client_ip := NULL;
    END;

    IF TG_NARGS > 0 THEN
        EXECUTE format('SELECT ($1).%I::integer', TG_ARGV[0]) INTO v_record_id USING NEW;
    END IF;

    -- Build JSON snapshots and scrub sensitive keys.
    IF TG_OP = 'UPDATE' THEN
        v_old_json := to_jsonb(OLD) - v_redacted;
    END IF;
    v_new_json := to_jsonb(NEW) - v_redacted;

    INSERT INTO uni_sys.system_audit_logs
        (user_id, action_type, table_name, record_id, old_value, new_value, ip_address)
    VALUES (
        v_user_id,
        TG_OP,
        TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME,
        v_record_id,
        v_old_json::text,
        v_new_json::text,
        v_client_ip
    );
    RETURN NEW;
END;
$_$;


--
-- Name: make_immutable_tsrange(time without time zone, time without time zone); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.make_immutable_tsrange(p_start time without time zone, p_end time without time zone) RETURNS tsrange
    LANGUAGE plpgsql IMMUTABLE
    AS $$
BEGIN
    RETURN tsrange(('2000-01-01 ' || p_start)::timestamp, ('2000-01-01 ' || p_end)::timestamp, '[)');
END;
$$;


--
-- Name: update_timestamp(); Type: FUNCTION; Schema: uni_sys; Owner: -
--

CREATE FUNCTION uni_sys.update_timestamp() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: academic_years; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.academic_years (
    year_id integer NOT NULL,
    label character varying(10),
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: academic_years_year_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.academic_years_year_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: academic_years_year_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.academic_years_year_id_seq OWNED BY uni_sys.academic_years.year_id;


--
-- Name: activity_sessions; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.activity_sessions (
    session_id integer NOT NULL,
    module_id integer,
    teacher_id integer,
    room_id integer,
    group_id integer,
    start_time timestamp without time zone NOT NULL,
    end_time timestamp without time zone NOT NULL,
    session_type uni_sys.session_type_enum,
    qr_token text,
    qr_expiry timestamp without time zone,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_cancelled boolean DEFAULT false,
    cancel_reason text,
    timetable_slot_id integer,
    attendance_finalized boolean DEFAULT false NOT NULL,
    CONSTRAINT chk_session_times CHECK ((end_time > start_time))
);


--
-- Name: activity_sessions_session_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.activity_sessions_session_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: activity_sessions_session_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.activity_sessions_session_id_seq OWNED BY uni_sys.activity_sessions.session_id;


--
-- Name: announcement_reads; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.announcement_reads (
    announcement_id integer NOT NULL,
    user_id integer NOT NULL,
    read_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: announcements; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.announcements (
    announcement_id integer NOT NULL,
    sender_id integer,
    title character varying(100) NOT NULL,
    message text NOT NULL,
    target_group_id integer,
    target_section_id integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_pinned boolean DEFAULT false,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    target_specialty_id integer,
    is_broadcast boolean DEFAULT false NOT NULL,
    visibility_level uni_sys.visibility_level_enum DEFAULT 'PUBLIC'::uni_sys.visibility_level_enum NOT NULL,
    target_club_id integer,
    CONSTRAINT chk_announcement_single_target CHECK (((((((is_broadcast)::integer + ((target_specialty_id IS NOT NULL))::integer) + ((target_section_id IS NOT NULL))::integer) + ((target_group_id IS NOT NULL))::integer) + ((target_club_id IS NOT NULL))::integer) = 1))
);


--
-- Name: announcements_announcement_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.announcements_announcement_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: announcements_announcement_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.announcements_announcement_id_seq OWNED BY uni_sys.announcements.announcement_id;


--
-- Name: assignment_submissions; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.assignment_submissions (
    submission_id integer NOT NULL,
    assignment_id integer NOT NULL,
    student_id integer NOT NULL,
    file_url character varying(500) NOT NULL,
    file_name character varying(255) NOT NULL,
    comment text,
    submitted_at timestamp without time zone DEFAULT now() NOT NULL,
    is_late boolean DEFAULT false NOT NULL,
    grade numeric(5,2),
    feedback text,
    graded_at timestamp without time zone,
    graded_by integer
);


--
-- Name: assignment_submissions_submission_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.assignment_submissions_submission_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: assignment_submissions_submission_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.assignment_submissions_submission_id_seq OWNED BY uni_sys.assignment_submissions.submission_id;


--
-- Name: assignments; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.assignments (
    assignment_id integer NOT NULL,
    module_id integer NOT NULL,
    teacher_id integer NOT NULL,
    group_id integer,
    title character varying(200) NOT NULL,
    description text NOT NULL,
    attachment_url character varying(500),
    attachment_name character varying(255),
    due_at timestamp without time zone NOT NULL,
    max_points numeric(5,2) DEFAULT 20 NOT NULL,
    allow_late boolean DEFAULT true NOT NULL,
    is_published boolean DEFAULT true NOT NULL,
    is_deleted boolean DEFAULT false NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    updated_at timestamp without time zone DEFAULT now() NOT NULL
);


--
-- Name: assignments_assignment_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.assignments_assignment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: assignments_assignment_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.assignments_assignment_id_seq OWNED BY uni_sys.assignments.assignment_id;


--
-- Name: attendance; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.attendance (
    attendance_id integer NOT NULL,
    session_id integer,
    student_id integer,
    status character varying(15) DEFAULT 'PRESENT'::character varying NOT NULL,
    marked_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    marked_by integer,
    justified boolean DEFAULT false,
    justification_details text,
    document_path character varying(255),
    CONSTRAINT attendance_status_check CHECK (((status)::text = ANY ((ARRAY['PRESENT'::character varying, 'ABSENT'::character varying, 'LATE'::character varying, 'EXCUSED'::character varying, 'UNMARKED_PRESENT'::character varying, 'PENDING_REVIEW'::character varying])::text[])))
);


--
-- Name: attendance_attendance_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.attendance_attendance_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_attendance_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.attendance_attendance_id_seq OWNED BY uni_sys.attendance.attendance_id;


--
-- Name: chat_channel_mutes; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.chat_channel_mutes (
    channel_id integer NOT NULL,
    user_id integer NOT NULL,
    muted_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: chat_channels; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.chat_channels (
    channel_id integer NOT NULL,
    name character varying(100),
    is_group boolean DEFAULT false,
    created_by integer,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: chat_channels_channel_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.chat_channels_channel_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: chat_channels_channel_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.chat_channels_channel_id_seq OWNED BY uni_sys.chat_channels.channel_id;


--
-- Name: chat_members; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.chat_members (
    channel_id integer NOT NULL,
    user_id integer NOT NULL,
    joined_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: club_memberships; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.club_memberships (
    club_id integer NOT NULL,
    student_id integer NOT NULL,
    role character varying(50) DEFAULT 'MEMBER'::character varying,
    joined_at date DEFAULT CURRENT_DATE,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: clubs; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.clubs (
    club_id integer NOT NULL,
    name character varying(100) NOT NULL,
    description text,
    president_id integer,
    logo_url text,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer
);


--
-- Name: clubs_club_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.clubs_club_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: clubs_club_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.clubs_club_id_seq OWNED BY uni_sys.clubs.club_id;


--
-- Name: course_resources; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.course_resources (
    resource_id integer NOT NULL,
    module_id integer,
    teacher_id integer,
    title character varying(150) NOT NULL,
    description text,
    resource_type uni_sys.resource_type_enum,
    file_url text NOT NULL,
    uploaded_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_public boolean DEFAULT true,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    resource_order integer DEFAULT 0,
    chapter_name character varying(255),
    chapter_number integer,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer
);


--
-- Name: course_resources_resource_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.course_resources_resource_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: course_resources_resource_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.course_resources_resource_id_seq OWNED BY uni_sys.course_resources.resource_id;


--
-- Name: curriculum; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.curriculum (
    curriculum_id integer NOT NULL,
    year_id integer,
    specialty_id integer,
    module_id integer,
    semester integer,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    study_year smallint,
    CONSTRAINT curriculum_semester_check CHECK ((semester = ANY (ARRAY[1, 2]))),
    CONSTRAINT curriculum_study_year_check CHECK (((study_year >= 1) AND (study_year <= 5)))
);


--
-- Name: COLUMN curriculum.study_year; Type: COMMENT; Schema: uni_sys; Owner: -
--

COMMENT ON COLUMN uni_sys.curriculum.study_year IS 'Formation year within the degree programme (1 = 1st year, 2 = 2nd year, …).
     Null means the value has not been set yet (legacy rows).';


--
-- Name: curriculum_curriculum_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.curriculum_curriculum_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: curriculum_curriculum_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.curriculum_curriculum_id_seq OWNED BY uni_sys.curriculum.curriculum_id;


--
-- Name: developer_profiles; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.developer_profiles (
    user_id integer NOT NULL,
    team character varying(100),
    access_level character varying(20) DEFAULT 'READ_ONLY'::character varying,
    github_handle character varying(100),
    notes text,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT developer_profiles_access_level_check CHECK (((access_level)::text = ANY ((ARRAY['READ_ONLY'::character varying, 'READ_WRITE'::character varying, 'FULL'::character varying])::text[])))
);


--
-- Name: discussion_replies; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.discussion_replies (
    reply_id integer NOT NULL,
    thread_id integer NOT NULL,
    author_id integer NOT NULL,
    content text NOT NULL,
    attachment_url character varying(500),
    attachment_name character varying(255),
    is_deleted boolean DEFAULT false NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL
);


--
-- Name: discussion_replies_reply_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.discussion_replies_reply_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: discussion_replies_reply_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.discussion_replies_reply_id_seq OWNED BY uni_sys.discussion_replies.reply_id;


--
-- Name: discussion_reply_likes; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.discussion_reply_likes (
    reply_id integer NOT NULL,
    user_id integer NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL
);


--
-- Name: discussion_thread_mutes; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.discussion_thread_mutes (
    thread_id integer NOT NULL,
    user_id integer NOT NULL,
    muted_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: discussion_threads; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.discussion_threads (
    thread_id integer NOT NULL,
    author_id integer NOT NULL,
    title character varying(200) NOT NULL,
    body text NOT NULL,
    tag character varying(40) NOT NULL,
    attachment_url character varying(500),
    attachment_name character varying(255),
    is_resolved boolean DEFAULT false NOT NULL,
    is_deleted boolean DEFAULT false NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    updated_at timestamp without time zone DEFAULT now() NOT NULL,
    best_answer_reply_id integer
);


--
-- Name: discussion_threads_thread_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.discussion_threads_thread_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: discussion_threads_thread_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.discussion_threads_thread_id_seq OWNED BY uni_sys.discussion_threads.thread_id;


--
-- Name: enrollments; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.enrollments (
    enrollment_id integer NOT NULL,
    student_id integer NOT NULL,
    module_id integer NOT NULL,
    academic_year_id integer,
    status character varying(20) DEFAULT 'ACTIVE'::character varying NOT NULL,
    enrolled_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT enrollments_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DROPPED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: enrollments_enrollment_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.enrollments_enrollment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: enrollments_enrollment_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.enrollments_enrollment_id_seq OWNED BY uni_sys.enrollments.enrollment_id;


--
-- Name: export_logs; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.export_logs (
    export_id integer NOT NULL,
    user_id integer,
    table_exported character varying(100),
    format character varying(10),
    exported_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: export_logs_export_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.export_logs_export_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: export_logs_export_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.export_logs_export_id_seq OWNED BY uni_sys.export_logs.export_id;


--
-- Name: grade_history; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.grade_history (
    history_id integer NOT NULL,
    grade_id integer,
    changed_by integer,
    old_final_mark numeric(4,2),
    new_final_mark numeric(4,2),
    change_reason text,
    changed_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: grade_history_history_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.grade_history_history_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: grade_history_history_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.grade_history_history_id_seq OWNED BY uni_sys.grade_history.history_id;


--
-- Name: grade_submission_requests; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.grade_submission_requests (
    id integer NOT NULL,
    teacher_id integer NOT NULL,
    module_id integer NOT NULL,
    semester smallint NOT NULL,
    deadline timestamp without time zone,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    created_by integer,
    created_at timestamp without time zone DEFAULT now() NOT NULL,
    completed_at timestamp without time zone,
    CONSTRAINT grade_submission_requests_semester_check CHECK ((semester = ANY (ARRAY[1, 2]))),
    CONSTRAINT grade_submission_requests_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'DONE'::character varying])::text[])))
);


--
-- Name: grade_submission_requests_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.grade_submission_requests_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: grade_submission_requests_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.grade_submission_requests_id_seq OWNED BY uni_sys.grade_submission_requests.id;


--
-- Name: grades; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.grades (
    grade_id integer NOT NULL,
    student_id integer,
    module_id integer,
    midterm_mark numeric(4,2) DEFAULT 0,
    assiduity_mark numeric(4,2) DEFAULT 0,
    final_exam_mark numeric(4,2) DEFAULT 0,
    oral_rattrapage numeric(4,2),
    written_rattrapage numeric(4,2),
    year_id integer,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    final_mark numeric(4,2),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    deleted_at timestamp without time zone,
    deleted_by integer,
    semester smallint,
    CONSTRAINT chk_exam_mark CHECK (((final_exam_mark >= (0)::numeric) AND (final_exam_mark <= (20)::numeric))),
    CONSTRAINT chk_final CHECK (((final_mark >= (0)::numeric) AND (final_mark <= (20)::numeric))),
    CONSTRAINT chk_oral_rattrapage CHECK (((oral_rattrapage IS NULL) OR ((oral_rattrapage >= (0)::numeric) AND (oral_rattrapage <= (20)::numeric)))),
    CONSTRAINT chk_td_mark CHECK (((assiduity_mark >= (0)::numeric) AND (assiduity_mark <= (20)::numeric))),
    CONSTRAINT chk_tp_mark CHECK (((midterm_mark >= (0)::numeric) AND (midterm_mark <= (20)::numeric))),
    CONSTRAINT chk_written_rattrapage CHECK (((written_rattrapage IS NULL) OR ((written_rattrapage >= (0)::numeric) AND (written_rattrapage <= (20)::numeric)))),
    CONSTRAINT grades_semester_check CHECK ((semester = ANY (ARRAY[1, 2])))
);


--
-- Name: grades_grade_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.grades_grade_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: grades_grade_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.grades_grade_id_seq OWNED BY uni_sys.grades.grade_id;


--
-- Name: message_attachments; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.message_attachments (
    attachment_id integer NOT NULL,
    message_id integer,
    file_url text NOT NULL,
    file_type character varying(50),
    file_name character varying(255),
    file_size bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: message_attachments_attachment_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.message_attachments_attachment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: message_attachments_attachment_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.message_attachments_attachment_id_seq OWNED BY uni_sys.message_attachments.attachment_id;


--
-- Name: message_reads; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.message_reads (
    message_id integer NOT NULL,
    user_id integer NOT NULL,
    read_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: messages; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.messages (
    message_id integer NOT NULL,
    channel_id integer,
    sender_id integer,
    content text NOT NULL,
    sent_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    edited_at timestamp without time zone,
    attachment_url character varying(500),
    attachment_name character varying(255)
);


--
-- Name: messages_message_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.messages_message_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: messages_message_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.messages_message_id_seq OWNED BY uni_sys.messages.message_id;


--
-- Name: module_prerequisites; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.module_prerequisites (
    module_id integer NOT NULL,
    prereq_id integer NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: module_teachers; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.module_teachers (
    id integer NOT NULL,
    module_id integer NOT NULL,
    teacher_id integer NOT NULL,
    session_type character varying(10) DEFAULT 'CM'::character varying NOT NULL,
    created_at timestamp without time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE module_teachers; Type: COMMENT; Schema: uni_sys; Owner: -
--

COMMENT ON TABLE uni_sys.module_teachers IS 'Direct teacher-module responsibility assignments (CM/TD/TP). Distinct from timetable — timetable carries room/time; this carries who is accountable for each pedagogical session type.';


--
-- Name: module_teachers_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.module_teachers_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: module_teachers_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.module_teachers_id_seq OWNED BY uni_sys.module_teachers.id;


--
-- Name: modules; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.modules (
    module_id integer NOT NULL,
    name character varying(100) NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    coefficient integer DEFAULT 1,
    ects_credits integer DEFAULT 0,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    code character varying(20),
    description text
);


--
-- Name: modules_module_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.modules_module_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: modules_module_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.modules_module_id_seq OWNED BY uni_sys.modules.module_id;


--
-- Name: notifications; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.notifications (
    notification_id integer NOT NULL,
    user_id integer NOT NULL,
    type character varying(30) NOT NULL,
    title character varying(150) NOT NULL,
    body text,
    is_read boolean DEFAULT false,
    reference_table character varying(50),
    reference_id integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    link character varying(500)
);


--
-- Name: notifications_notification_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.notifications_notification_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: notifications_notification_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.notifications_notification_id_seq OWNED BY uni_sys.notifications.notification_id;


--
-- Name: office_hours; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.office_hours (
    slot_id integer NOT NULL,
    teacher_id integer,
    day_of_week character varying(15),
    start_time time without time zone NOT NULL,
    end_time time without time zone NOT NULL,
    location character varying(50),
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: office_hours_slot_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.office_hours_slot_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: office_hours_slot_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.office_hours_slot_id_seq OWNED BY uni_sys.office_hours.slot_id;


--
-- Name: password_resets; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.password_resets (
    reset_id integer NOT NULL,
    user_id integer NOT NULL,
    token text NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    used boolean DEFAULT false,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: password_resets_reset_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.password_resets_reset_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: password_resets_reset_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.password_resets_reset_id_seq OWNED BY uni_sys.password_resets.reset_id;


--
-- Name: resource_comments; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.resource_comments (
    comment_id integer NOT NULL,
    resource_id integer,
    user_id integer,
    content text NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: resource_comments_comment_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.resource_comments_comment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: resource_comments_comment_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.resource_comments_comment_id_seq OWNED BY uni_sys.resource_comments.comment_id;


--
-- Name: reunion_attendees; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.reunion_attendees (
    reunion_id integer NOT NULL,
    user_id integer NOT NULL,
    attended boolean DEFAULT false,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: reunions; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.reunions (
    reunion_id integer NOT NULL,
    organizer_id integer,
    title character varying(150) NOT NULL,
    agenda text,
    start_time timestamp without time zone NOT NULL,
    end_time timestamp without time zone NOT NULL,
    room_id integer,
    required_role uni_sys.visibility_level_enum DEFAULT 'DELEGATES_ONLY'::uni_sys.visibility_level_enum,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_reunion_times CHECK ((end_time > start_time))
);


--
-- Name: reunions_reunion_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.reunions_reunion_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: reunions_reunion_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.reunions_reunion_id_seq OWNED BY uni_sys.reunions.reunion_id;


--
-- Name: rooms; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.rooms (
    room_id integer NOT NULL,
    name character varying(50) NOT NULL,
    room_type character varying(20) NOT NULL,
    capacity integer NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    has_projector boolean DEFAULT false,
    has_computers boolean DEFAULT false,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: rooms_room_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.rooms_room_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: rooms_room_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.rooms_room_id_seq OWNED BY uni_sys.rooms.room_id;


--
-- Name: sections; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.sections (
    section_id integer NOT NULL,
    year_id integer,
    specialty_id integer,
    name character(1),
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    study_year smallint,
    CONSTRAINT sections_study_year_check CHECK (((study_year >= 1) AND (study_year <= 5)))
);


--
-- Name: COLUMN sections.study_year; Type: COMMENT; Schema: uni_sys; Owner: -
--

COMMENT ON COLUMN uni_sys.sections.study_year IS 'Formation year within the degree programme (1 = 1st year, 2 = 2nd year, …).
     Existing rows should be updated manually: UPDATE uni_sys.sections SET study_year = 1 WHERE ...';


--
-- Name: sections_section_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.sections_section_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: sections_section_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.sections_section_id_seq OWNED BY uni_sys.sections.section_id;


--
-- Name: specialties; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.specialties (
    specialty_id integer NOT NULL,
    name character varying(100) NOT NULL,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: specialties_specialty_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.specialties_specialty_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: specialties_specialty_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.specialties_specialty_id_seq OWNED BY uni_sys.specialties.specialty_id;


--
-- Name: student_groups; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.student_groups (
    group_id integer NOT NULL,
    section_id integer,
    group_number integer,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: student_groups_group_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.student_groups_group_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: student_groups_group_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.student_groups_group_id_seq OWNED BY uni_sys.student_groups.group_id;


--
-- Name: student_profiles; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.student_profiles (
    user_id integer NOT NULL,
    group_id integer,
    has_repeated_before boolean DEFAULT false,
    enrollment_status character varying(20) DEFAULT 'ACTIVE'::character varying,
    is_delegate boolean DEFAULT false,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    student_id_number character varying(20),
    section_id integer,
    CONSTRAINT student_profiles_enrollment_status_check CHECK (((enrollment_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PAUSED'::character varying, 'EXCLUDED'::character varying])::text[])))
);


--
-- Name: submission_participants; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.submission_participants (
    submission_id integer NOT NULL,
    student_id integer NOT NULL
);


--
-- Name: system_audit_logs; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.system_audit_logs (
    log_id integer NOT NULL,
    user_id integer,
    action_type character varying(50),
    table_name character varying(50),
    record_id integer,
    old_value text,
    new_value text,
    ip_address character varying(45),
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: system_audit_logs_log_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.system_audit_logs_log_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: system_audit_logs_log_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.system_audit_logs_log_id_seq OWNED BY uni_sys.system_audit_logs.log_id;


--
-- Name: system_backups; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.system_backups (
    backup_id integer NOT NULL,
    performed_by integer,
    backup_date timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    file_name character varying(255),
    status character varying(50)
);


--
-- Name: system_backups_backup_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.system_backups_backup_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: system_backups_backup_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.system_backups_backup_id_seq OWNED BY uni_sys.system_backups.backup_id;


--
-- Name: teacher_profiles; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.teacher_profiles (
    user_id integer NOT NULL,
    department character varying(150),
    research_area text,
    office_location character varying(100),
    office_number character varying(20),
    personal_website text,
    bio_extended text,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    academic_rank uni_sys.academic_rank_enum DEFAULT 'PERMANENT'::uni_sys.academic_rank_enum,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    deleted_by integer,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: timetable; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.timetable (
    slot_id integer NOT NULL,
    section_id integer,
    group_id integer,
    module_id integer,
    teacher_id integer,
    room_id integer,
    day_of_week character varying(10) NOT NULL,
    start_time time without time zone NOT NULL,
    end_time time without time zone NOT NULL,
    session_type uni_sys.session_type_enum NOT NULL,
    effective_from date,
    effective_to date,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT timetable_check CHECK ((end_time > start_time)),
    CONSTRAINT timetable_day_of_week_check CHECK (((day_of_week)::text = ANY ((ARRAY['Monday'::character varying, 'Tuesday'::character varying, 'Wednesday'::character varying, 'Thursday'::character varying, 'Friday'::character varying, 'Saturday'::character varying])::text[]))),
    CONSTRAINT timetable_session_type_check CHECK (((session_type)::text = ANY (ARRAY[('LECTURE'::character varying)::text, ('TUTORIAL'::character varying)::text, ('PRACTICAL'::character varying)::text])))
);


--
-- Name: timetable_slot_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.timetable_slot_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: timetable_slot_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.timetable_slot_id_seq OWNED BY uni_sys.timetable.slot_id;


--
-- Name: user_preferences; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.user_preferences (
    user_id integer NOT NULL,
    dark_mode boolean DEFAULT false,
    language character varying(10) DEFAULT 'En'::character varying,
    notif_email boolean DEFAULT true,
    notif_push boolean DEFAULT true,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: users; Type: TABLE; Schema: uni_sys; Owner: -
--

CREATE TABLE uni_sys.users (
    user_id integer NOT NULL,
    username character varying(50) NOT NULL,
    password_hash text NOT NULL,
    role uni_sys.user_role_enum NOT NULL,
    full_name character varying(100) NOT NULL,
    email character varying(150) NOT NULL,
    phone_number character varying(20),
    address text,
    profile_picture_url text,
    bio text,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    salt character varying(64),
    is_active boolean DEFAULT true,
    last_login timestamp without time zone,
    is_deleted boolean DEFAULT false,
    deleted_at timestamp without time zone,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    deleted_by integer
);


--
-- Name: users_user_id_seq; Type: SEQUENCE; Schema: uni_sys; Owner: -
--

CREATE SEQUENCE uni_sys.users_user_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: users_user_id_seq; Type: SEQUENCE OWNED BY; Schema: uni_sys; Owner: -
--

ALTER SEQUENCE uni_sys.users_user_id_seq OWNED BY uni_sys.users.user_id;


--
-- Name: vw_student_attendance_risk; Type: VIEW; Schema: uni_sys; Owner: -
--

CREATE VIEW uni_sys.vw_student_attendance_risk AS
 SELECT s.user_id,
    u.full_name,
    m.name AS module_name,
    count(a.attendance_id) AS total_sessions,
    count(
        CASE
            WHEN (((a.status)::text = 'ABSENT'::text) AND (a.justified = false)) THEN 1
            ELSE NULL::integer
        END) AS unexcused_absences,
    round((((count(
        CASE
            WHEN (((a.status)::text = 'ABSENT'::text) AND (a.justified = false)) THEN 1
            ELSE NULL::integer
        END))::numeric / (NULLIF(count(a.attendance_id), 0))::numeric) * (100)::numeric), 2) AS absence_percentage
   FROM ((((uni_sys.student_profiles s
     JOIN uni_sys.users u ON ((s.user_id = u.user_id)))
     JOIN uni_sys.attendance a ON ((s.user_id = a.student_id)))
     JOIN uni_sys.activity_sessions sess ON ((a.session_id = sess.session_id)))
     JOIN uni_sys.modules m ON ((sess.module_id = m.module_id)))
  GROUP BY s.user_id, u.full_name, m.name;


--
-- Name: vw_student_gpa; Type: VIEW; Schema: uni_sys; Owner: -
--

CREATE VIEW uni_sys.vw_student_gpa AS
 SELECT sp.user_id,
    u.full_name AS student_name,
    spec.name AS specialty,
    ay.label AS academic_year,
    round(avg(g.final_mark), 2) AS general_average,
    count(g.grade_id) AS modules_graded,
    count(
        CASE
            WHEN (g.final_mark >= (10)::numeric) THEN 1
            ELSE NULL::integer
        END) AS modules_passed
   FROM ((((((uni_sys.student_profiles sp
     JOIN uni_sys.users u ON ((sp.user_id = u.user_id)))
     LEFT JOIN uni_sys.student_groups sg ON ((sp.group_id = sg.group_id)))
     LEFT JOIN uni_sys.sections s ON ((sg.section_id = s.section_id)))
     LEFT JOIN uni_sys.specialties spec ON ((s.specialty_id = spec.specialty_id)))
     JOIN uni_sys.grades g ON ((g.student_id = sp.user_id)))
     JOIN uni_sys.academic_years ay ON ((g.year_id = ay.year_id)))
  WHERE (g.is_deleted = false)
  GROUP BY sp.user_id, u.full_name, spec.name, ay.label;


--
-- Name: vw_student_transcript; Type: VIEW; Schema: uni_sys; Owner: -
--

CREATE VIEW uni_sys.vw_student_transcript AS
 SELECT g.student_id,
    u.full_name AS student_name,
    ay.label AS academic_period,
    g.semester,
    m.name AS module_name,
    m.coefficient,
    g.midterm_mark AS td_mark,
    g.assiduity_mark AS tp_mark,
    g.final_exam_mark AS exam_mark,
    g.final_mark,
        CASE
            WHEN (g.final_mark >= (10)::numeric) THEN 'Passed'::text
            ELSE 'Failed'::text
        END AS observation
   FROM (((uni_sys.grades g
     JOIN uni_sys.users u ON ((g.student_id = u.user_id)))
     JOIN uni_sys.modules m ON ((g.module_id = m.module_id)))
     LEFT JOIN uni_sys.academic_years ay ON ((g.year_id = ay.year_id)))
  WHERE (g.is_deleted = false);


--
-- Name: vw_teacher_workload; Type: VIEW; Schema: uni_sys; Owner: -
--

CREATE VIEW uni_sys.vw_teacher_workload AS
 SELECT u.user_id,
    u.full_name AS teacher_name,
    u.email,
    tp.academic_rank,
    count(t.slot_id) FILTER (WHERE (t.session_type = 'LECTURE'::uni_sys.session_type_enum)) AS weekly_lectures,
    count(t.slot_id) FILTER (WHERE (t.session_type = 'TUTORIAL'::uni_sys.session_type_enum)) AS weekly_tutorials,
    string_agg(DISTINCT (m.name)::text, ', '::text) AS modules_list
   FROM (((uni_sys.users u
     LEFT JOIN uni_sys.teacher_profiles tp ON ((u.user_id = tp.user_id)))
     LEFT JOIN uni_sys.timetable t ON ((u.user_id = t.teacher_id)))
     LEFT JOIN uni_sys.modules m ON (((t.module_id = m.module_id) AND (m.is_deleted = false))))
  WHERE ((u.role = 'TEACHER'::uni_sys.user_role_enum) AND (u.is_deleted = false))
  GROUP BY u.user_id, u.full_name, u.email, tp.academic_rank;


--
-- Name: academic_years year_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.academic_years ALTER COLUMN year_id SET DEFAULT nextval('uni_sys.academic_years_year_id_seq'::regclass);


--
-- Name: activity_sessions session_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions ALTER COLUMN session_id SET DEFAULT nextval('uni_sys.activity_sessions_session_id_seq'::regclass);


--
-- Name: announcements announcement_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements ALTER COLUMN announcement_id SET DEFAULT nextval('uni_sys.announcements_announcement_id_seq'::regclass);


--
-- Name: assignment_submissions submission_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions ALTER COLUMN submission_id SET DEFAULT nextval('uni_sys.assignment_submissions_submission_id_seq'::regclass);


--
-- Name: assignments assignment_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignments ALTER COLUMN assignment_id SET DEFAULT nextval('uni_sys.assignments_assignment_id_seq'::regclass);


--
-- Name: attendance attendance_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance ALTER COLUMN attendance_id SET DEFAULT nextval('uni_sys.attendance_attendance_id_seq'::regclass);


--
-- Name: chat_channels channel_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channels ALTER COLUMN channel_id SET DEFAULT nextval('uni_sys.chat_channels_channel_id_seq'::regclass);


--
-- Name: clubs club_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.clubs ALTER COLUMN club_id SET DEFAULT nextval('uni_sys.clubs_club_id_seq'::regclass);


--
-- Name: course_resources resource_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.course_resources ALTER COLUMN resource_id SET DEFAULT nextval('uni_sys.course_resources_resource_id_seq'::regclass);


--
-- Name: curriculum curriculum_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum ALTER COLUMN curriculum_id SET DEFAULT nextval('uni_sys.curriculum_curriculum_id_seq'::regclass);


--
-- Name: discussion_replies reply_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_replies ALTER COLUMN reply_id SET DEFAULT nextval('uni_sys.discussion_replies_reply_id_seq'::regclass);


--
-- Name: discussion_threads thread_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_threads ALTER COLUMN thread_id SET DEFAULT nextval('uni_sys.discussion_threads_thread_id_seq'::regclass);


--
-- Name: enrollments enrollment_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments ALTER COLUMN enrollment_id SET DEFAULT nextval('uni_sys.enrollments_enrollment_id_seq'::regclass);


--
-- Name: export_logs export_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.export_logs ALTER COLUMN export_id SET DEFAULT nextval('uni_sys.export_logs_export_id_seq'::regclass);


--
-- Name: grade_history history_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_history ALTER COLUMN history_id SET DEFAULT nextval('uni_sys.grade_history_history_id_seq'::regclass);


--
-- Name: grade_submission_requests id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests ALTER COLUMN id SET DEFAULT nextval('uni_sys.grade_submission_requests_id_seq'::regclass);


--
-- Name: grades grade_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades ALTER COLUMN grade_id SET DEFAULT nextval('uni_sys.grades_grade_id_seq'::regclass);


--
-- Name: message_attachments attachment_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_attachments ALTER COLUMN attachment_id SET DEFAULT nextval('uni_sys.message_attachments_attachment_id_seq'::regclass);


--
-- Name: messages message_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.messages ALTER COLUMN message_id SET DEFAULT nextval('uni_sys.messages_message_id_seq'::regclass);


--
-- Name: module_teachers id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_teachers ALTER COLUMN id SET DEFAULT nextval('uni_sys.module_teachers_id_seq'::regclass);


--
-- Name: modules module_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.modules ALTER COLUMN module_id SET DEFAULT nextval('uni_sys.modules_module_id_seq'::regclass);


--
-- Name: notifications notification_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.notifications ALTER COLUMN notification_id SET DEFAULT nextval('uni_sys.notifications_notification_id_seq'::regclass);


--
-- Name: office_hours slot_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.office_hours ALTER COLUMN slot_id SET DEFAULT nextval('uni_sys.office_hours_slot_id_seq'::regclass);


--
-- Name: password_resets reset_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.password_resets ALTER COLUMN reset_id SET DEFAULT nextval('uni_sys.password_resets_reset_id_seq'::regclass);


--
-- Name: resource_comments comment_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.resource_comments ALTER COLUMN comment_id SET DEFAULT nextval('uni_sys.resource_comments_comment_id_seq'::regclass);


--
-- Name: reunions reunion_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunions ALTER COLUMN reunion_id SET DEFAULT nextval('uni_sys.reunions_reunion_id_seq'::regclass);


--
-- Name: rooms room_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.rooms ALTER COLUMN room_id SET DEFAULT nextval('uni_sys.rooms_room_id_seq'::regclass);


--
-- Name: sections section_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections ALTER COLUMN section_id SET DEFAULT nextval('uni_sys.sections_section_id_seq'::regclass);


--
-- Name: specialties specialty_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.specialties ALTER COLUMN specialty_id SET DEFAULT nextval('uni_sys.specialties_specialty_id_seq'::regclass);


--
-- Name: student_groups group_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_groups ALTER COLUMN group_id SET DEFAULT nextval('uni_sys.student_groups_group_id_seq'::regclass);


--
-- Name: system_audit_logs log_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_audit_logs ALTER COLUMN log_id SET DEFAULT nextval('uni_sys.system_audit_logs_log_id_seq'::regclass);


--
-- Name: system_backups backup_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_backups ALTER COLUMN backup_id SET DEFAULT nextval('uni_sys.system_backups_backup_id_seq'::regclass);


--
-- Name: timetable slot_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable ALTER COLUMN slot_id SET DEFAULT nextval('uni_sys.timetable_slot_id_seq'::regclass);


--
-- Name: users user_id; Type: DEFAULT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.users ALTER COLUMN user_id SET DEFAULT nextval('uni_sys.users_user_id_seq'::regclass);


--
-- Data for Name: academic_years; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.academic_years (year_id, label, updated_at) FROM stdin;
1	2025-2026	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: activity_sessions; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.activity_sessions (session_id, module_id, teacher_id, room_id, group_id, start_time, end_time, session_type, qr_token, qr_expiry, updated_at, is_cancelled, cancel_reason, timetable_slot_id, attendance_finalized) FROM stdin;
\.


--
-- Data for Name: announcement_reads; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.announcement_reads (announcement_id, user_id, read_at) FROM stdin;
\.


--
-- Data for Name: announcements; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.announcements (announcement_id, sender_id, title, message, target_group_id, target_section_id, created_at, is_pinned, updated_at, target_specialty_id, is_broadcast, visibility_level, target_club_id) FROM stdin;
1	10	Welcome to Spring Semester 2025-2026	Classes resume on Sunday Feb 1st. Check your timetables and verify that you are enrolled in the correct modules.	\N	\N	2026-05-18 16:52:29.605905	t	2026-05-18 16:52:29.605905	\N	t	PUBLIC	\N
2	10	Library opening hours updated	The central library will be open until 22:00 on weekdays during the exam period.	\N	\N	2026-05-18 16:52:29.605905	f	2026-05-18 16:52:29.605905	\N	t	PUBLIC	\N
3	11	Final exam schedule published	The final-exam schedule for S2 and S4 has been published. Please consult your timetable.	\N	\N	2026-05-18 16:52:29.605905	t	2026-05-18 16:52:29.605905	\N	t	STUDENTS_ONLY	\N
4	20	Reminder: TP1 due this Friday	TP1 on linked lists is due Friday May 25. Late submissions allowed with -2 pts/day.	\N	1	2026-05-18 16:52:29.605905	f	2026-05-18 16:52:29.605905	\N	f	STUDENTS_ONLY	\N
5	21	Math Analysis revision session	Optional revision session on Saturday 10:00 in Amphi B for all Year-1 students.	\N	1	2026-05-18 16:52:29.605905	f	2026-05-18 16:52:29.605905	\N	f	STUDENTS_ONLY	\N
6	22	Lab-CS-1 reservation rules	Please book the lab in advance through the platform before bringing a class there.	\N	\N	2026-05-18 16:52:29.605905	f	2026-05-18 16:52:29.605905	\N	t	TEACHERS_ONLY	\N
\.


--
-- Data for Name: assignment_submissions; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.assignment_submissions (submission_id, assignment_id, student_id, file_url, file_name, comment, submitted_at, is_late, grade, feedback, graded_at, graded_by) FROM stdin;
\.


--
-- Data for Name: assignments; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.assignments (assignment_id, module_id, teacher_id, group_id, title, description, attachment_url, attachment_name, due_at, max_points, allow_late, is_published, is_deleted, created_at, updated_at) FROM stdin;
1	10	20	\N	TP1: Linked Lists	Implement singly and doubly linked lists in C. Submit a .zip of your sources.	\N	\N	2026-05-25 23:59:00	20.00	t	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	10	20	\N	TP2: Binary Search Trees	Implement BST with insert/delete/traversal. Report + code.	\N	\N	2026-06-05 23:59:00	20.00	t	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	14	22	\N	OS Lab: Process Scheduling	Simulate FCFS, SJF and Round-Robin schedulers. Provide plots.	\N	\N	2026-05-30 23:59:00	20.00	f	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
4	15	21	\N	Series convergence problem set	Solve the 10 attached exercises on numerical series.	\N	\N	2026-05-22 23:59:00	20.00	t	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
5	33	20	\N	OOP Project: Library Manager	Build a Java OOP application for managing a library. Submit code + UML diagram.	\N	\N	2026-06-10 23:59:00	30.00	t	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
6	30	20	\N	IS modeling — MERISE	Model the registration system using MCD/MLD MERISE notation.	\N	\N	2026-05-28 23:59:00	20.00	t	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
7	32	21	\N	Logic exercises set 1	Propositional logic — natural deduction proofs.	\N	\N	2026-05-20 23:59:00	20.00	f	t	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
8	11	22	\N	Electronics lab report 1	Diode rectifier circuits — measurements & analysis.	\N	\N	2026-06-02 23:59:00	20.00	t	f	f	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: attendance; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.attendance (attendance_id, session_id, student_id, status, marked_at, marked_by, justified, justification_details, document_path) FROM stdin;
\.


--
-- Data for Name: chat_channel_mutes; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.chat_channel_mutes (channel_id, user_id, muted_at) FROM stdin;
\.


--
-- Data for Name: chat_channels; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.chat_channels (channel_id, name, is_group, created_by, updated_at, is_deleted, deleted_at, deleted_by, created_at) FROM stdin;
1	Year 1 — Section A	t	10	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
2	Year 2 — Section A	t	10	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
3	Teachers	t	10	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: chat_members; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.chat_members (channel_id, user_id, joined_at, updated_at, created_at) FROM stdin;
1	100	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	101	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	102	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	103	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	104	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	105	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	106	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	107	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	108	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	109	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	110	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	111	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	112	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	113	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	114	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	115	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	20	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	21	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	22	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	23	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
1	10	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	116	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	117	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	118	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	119	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	120	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	121	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	122	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	123	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	124	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	125	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	126	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	127	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	128	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	129	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	130	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	131	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	20	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	21	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	22	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	23	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
2	10	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	20	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	21	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	22	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	23	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	10	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	11	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: club_memberships; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.club_memberships (club_id, student_id, role, joined_at, updated_at) FROM stdin;
1	100	PRESIDENT	2026-05-18	2026-05-18 16:52:29.605905
1	102	MEMBER	2026-05-18	2026-05-18 16:52:29.605905
1	108	MEMBER	2026-05-18	2026-05-18 16:52:29.605905
1	116	MEMBER	2026-05-18	2026-05-18 16:52:29.605905
2	116	PRESIDENT	2026-05-18	2026-05-18 16:52:29.605905
2	105	MEMBER	2026-05-18	2026-05-18 16:52:29.605905
2	121	MEMBER	2026-05-18	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: clubs; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.clubs (club_id, name, description, president_id, logo_url, updated_at, is_deleted, deleted_at, deleted_by) FROM stdin;
1	Computer Science Club	Workshops on programming, competitive coding, and tech talks.	100	\N	2026-05-18 16:52:29.605905	f	\N	\N
2	Math Society	Problem-solving sessions and Olympiad preparation.	116	\N	2026-05-18 16:52:29.605905	f	\N	\N
\.


--
-- Data for Name: course_resources; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.course_resources (resource_id, module_id, teacher_id, title, description, resource_type, file_url, uploaded_at, is_public, updated_at, resource_order, chapter_name, chapter_number, is_deleted, deleted_at, deleted_by) FROM stdin;
\.


--
-- Data for Name: curriculum; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.curriculum (curriculum_id, year_id, specialty_id, module_id, semester, updated_at, study_year) FROM stdin;
1	1	1	1	1	2026-05-18 16:52:29.605905	1
2	1	1	2	1	2026-05-18 16:52:29.605905	1
3	1	1	3	1	2026-05-18 16:52:29.605905	1
4	1	1	4	1	2026-05-18 16:52:29.605905	1
5	1	1	5	1	2026-05-18 16:52:29.605905	1
6	1	1	6	1	2026-05-18 16:52:29.605905	1
7	1	1	7	1	2026-05-18 16:52:29.605905	1
8	1	1	8	1	2026-05-18 16:52:29.605905	1
9	1	1	9	2	2026-05-18 16:52:29.605905	1
10	1	1	10	2	2026-05-18 16:52:29.605905	1
11	1	1	11	2	2026-05-18 16:52:29.605905	1
12	1	1	12	2	2026-05-18 16:52:29.605905	1
13	1	1	13	2	2026-05-18 16:52:29.605905	1
14	1	1	14	2	2026-05-18 16:52:29.605905	1
15	1	1	15	2	2026-05-18 16:52:29.605905	1
16	1	1	16	2	2026-05-18 16:52:29.605905	1
17	1	1	17	1	2026-05-18 16:52:29.605905	2
18	1	1	18	1	2026-05-18 16:52:29.605905	2
19	1	1	19	1	2026-05-18 16:52:29.605905	2
20	1	1	20	1	2026-05-18 16:52:29.605905	2
21	1	1	21	1	2026-05-18 16:52:29.605905	2
22	1	1	22	1	2026-05-18 16:52:29.605905	2
23	1	1	23	1	2026-05-18 16:52:29.605905	2
24	1	1	24	1	2026-05-18 16:52:29.605905	2
25	1	1	25	1	2026-05-18 16:52:29.605905	2
26	1	1	26	1	2026-05-18 16:52:29.605905	2
27	1	1	27	1	2026-05-18 16:52:29.605905	2
28	1	1	28	2	2026-05-18 16:52:29.605905	2
29	1	1	29	2	2026-05-18 16:52:29.605905	2
30	1	1	30	2	2026-05-18 16:52:29.605905	2
31	1	1	31	2	2026-05-18 16:52:29.605905	2
32	1	1	32	2	2026-05-18 16:52:29.605905	2
33	1	1	33	2	2026-05-18 16:52:29.605905	2
34	1	1	34	2	2026-05-18 16:52:29.605905	2
35	1	1	35	2	2026-05-18 16:52:29.605905	2
\.


--
-- Data for Name: developer_profiles; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.developer_profiles (user_id, team, access_level, github_handle, notes, created_at, updated_at) FROM stdin;
\.


--
-- Data for Name: discussion_replies; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.discussion_replies (reply_id, thread_id, author_id, content, attachment_url, attachment_name, is_deleted, created_at) FROM stdin;
\.


--
-- Data for Name: discussion_reply_likes; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.discussion_reply_likes (reply_id, user_id, created_at) FROM stdin;
\.


--
-- Data for Name: discussion_thread_mutes; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.discussion_thread_mutes (thread_id, user_id, muted_at) FROM stdin;
\.


--
-- Data for Name: discussion_threads; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.discussion_threads (thread_id, author_id, title, body, tag, attachment_url, attachment_name, is_resolved, is_deleted, created_at, updated_at, best_answer_reply_id) FROM stdin;
\.


--
-- Data for Name: enrollments; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.enrollments (enrollment_id, student_id, module_id, academic_year_id, status, enrolled_at, updated_at) FROM stdin;
2	100	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	100	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
4	100	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
5	100	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
6	100	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
7	100	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
8	100	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
9	100	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
10	100	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
11	100	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
12	100	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
13	100	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
14	100	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
15	100	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
16	100	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
17	100	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
18	101	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
19	101	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
20	101	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
21	101	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
22	101	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
23	101	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
24	101	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
25	101	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
26	101	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
27	101	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
28	101	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
29	101	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
30	101	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
31	101	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
32	101	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
33	101	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
34	102	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
35	102	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
36	102	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
37	102	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
38	102	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
39	102	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
40	102	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
41	102	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
42	102	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
43	102	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
44	102	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
45	102	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
46	102	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
47	102	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
48	102	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
49	102	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
50	103	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
51	103	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
52	103	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
53	103	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
54	103	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
55	103	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
56	103	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
57	103	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
58	103	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
59	103	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
60	103	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
61	103	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
62	103	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
63	103	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
64	103	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
65	103	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
66	104	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
67	104	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
68	104	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
69	104	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
70	104	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
71	104	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
72	104	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
73	104	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
74	104	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
75	104	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
76	104	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
77	104	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
78	104	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
79	104	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
80	104	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
81	104	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
82	105	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
83	105	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
84	105	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
85	105	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
86	105	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
87	105	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
88	105	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
89	105	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
90	105	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
91	105	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
92	105	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
93	105	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
94	105	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
95	105	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
96	105	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
97	105	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
98	106	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
99	106	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
100	106	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
101	106	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
102	106	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
103	106	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
104	106	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
105	106	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
106	106	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
107	106	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
108	106	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
109	106	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
110	106	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
111	106	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
112	106	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
113	106	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
114	107	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
115	107	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
116	107	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
117	107	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
118	107	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
119	107	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
120	107	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
121	107	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
122	107	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
123	107	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
124	107	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
125	107	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
126	107	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
127	107	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
128	107	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
129	107	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
130	108	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
131	108	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
132	108	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
133	108	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
134	108	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
135	108	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
136	108	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
137	108	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
138	108	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
139	108	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
140	108	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
141	108	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
142	108	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
143	108	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
144	108	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
145	108	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
146	109	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
147	109	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
148	109	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
149	109	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
150	109	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
151	109	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
152	109	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
153	109	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
154	109	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
155	109	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
156	109	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
157	109	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
158	109	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
159	109	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
160	109	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
161	109	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
162	110	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
163	110	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
164	110	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
165	110	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
166	110	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
167	110	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
168	110	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
169	110	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
170	110	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
171	110	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
172	110	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
173	110	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
174	110	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
175	110	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
176	110	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
177	110	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
178	111	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
179	111	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
180	111	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
181	111	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
182	111	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
183	111	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
184	111	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
185	111	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
186	111	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
187	111	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
188	111	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
189	111	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
190	111	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
191	111	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
192	111	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
193	111	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
194	112	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
195	112	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
196	112	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
197	112	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
198	112	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
199	112	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
200	112	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
201	112	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
202	112	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
203	112	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
204	112	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
205	112	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
206	112	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
207	112	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
208	112	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
209	112	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
210	113	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
211	113	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
212	113	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
213	113	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
214	113	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
215	113	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
216	113	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
217	113	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
218	113	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
219	113	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
220	113	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
221	113	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
222	113	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
223	113	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
224	113	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
225	113	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
226	114	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
227	114	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
228	114	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
229	114	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
230	114	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
231	114	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
232	114	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
233	114	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
234	114	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
235	114	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
236	114	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
237	114	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
238	114	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
239	114	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
240	114	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
241	114	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
242	115	1	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
243	115	2	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
244	115	3	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
245	115	4	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
246	115	5	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
247	115	6	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
248	115	7	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
249	115	8	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
250	115	9	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
251	115	10	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
252	115	11	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
253	115	12	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
254	115	13	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
255	115	14	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
256	115	15	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
257	115	16	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
258	116	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
259	116	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
260	116	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
261	116	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
262	116	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
263	116	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
264	116	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
265	116	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
266	116	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
267	116	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
268	116	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
269	116	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
270	116	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
271	116	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
272	116	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
273	116	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
274	116	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
275	116	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
276	116	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
277	117	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
278	117	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
279	117	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
280	117	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
281	117	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
282	117	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
283	117	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
284	117	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
285	117	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
286	117	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
287	117	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
288	117	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
289	117	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
290	117	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
291	117	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
292	117	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
293	117	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
294	117	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
295	117	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
296	118	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
297	118	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
298	118	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
299	118	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
300	118	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
301	118	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
302	118	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
303	118	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
304	118	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
305	118	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
306	118	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
307	118	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
308	118	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
309	118	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
310	118	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
311	118	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
312	118	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
313	118	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
314	118	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
315	119	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
316	119	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
317	119	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
318	119	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
319	119	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
320	119	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
321	119	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
322	119	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
323	119	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
324	119	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
325	119	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
326	119	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
327	119	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
328	119	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
329	119	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
330	119	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
331	119	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
332	119	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
333	119	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
334	120	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
335	120	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
336	120	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
337	120	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
338	120	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
339	120	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
340	120	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
341	120	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
342	120	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
343	120	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
344	120	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
345	120	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
346	120	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
347	120	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
348	120	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
349	120	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
350	120	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
351	120	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
352	120	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
353	121	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
354	121	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
355	121	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
356	121	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
357	121	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
358	121	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
359	121	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
360	121	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
361	121	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
362	121	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
363	121	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
364	121	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
365	121	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
366	121	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
367	121	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
368	121	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
369	121	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
370	121	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
371	121	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
372	122	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
373	122	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
374	122	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
375	122	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
376	122	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
377	122	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
378	122	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
379	122	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
380	122	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
381	122	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
382	122	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
383	122	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
384	122	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
385	122	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
386	122	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
387	122	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
388	122	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
389	122	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
390	122	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
391	123	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
392	123	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
393	123	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
394	123	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
395	123	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
396	123	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
397	123	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
398	123	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
399	123	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
400	123	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
401	123	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
402	123	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
403	123	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
404	123	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
405	123	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
406	123	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
407	123	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
408	123	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
409	123	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
410	124	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
411	124	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
412	124	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
413	124	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
414	124	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
415	124	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
416	124	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
417	124	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
418	124	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
419	124	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
420	124	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
421	124	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
422	124	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
423	124	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
424	124	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
425	124	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
426	124	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
427	124	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
428	124	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
429	125	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
430	125	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
431	125	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
432	125	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
433	125	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
434	125	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
435	125	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
436	125	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
437	125	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
438	125	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
439	125	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
440	125	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
441	125	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
442	125	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
443	125	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
444	125	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
445	125	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
446	125	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
447	125	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
448	126	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
449	126	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
450	126	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
451	126	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
452	126	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
453	126	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
454	126	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
455	126	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
456	126	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
457	126	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
458	126	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
459	126	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
460	126	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
461	126	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
462	126	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
463	126	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
464	126	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
465	126	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
466	126	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
467	127	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
468	127	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
469	127	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
470	127	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
471	127	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
472	127	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
473	127	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
474	127	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
475	127	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
476	127	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
477	127	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
478	127	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
479	127	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
480	127	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
481	127	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
482	127	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
483	127	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
484	127	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
485	127	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
486	128	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
487	128	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
488	128	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
489	128	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
490	128	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
491	128	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
492	128	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
493	128	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
494	128	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
495	128	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
496	128	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
497	128	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
498	128	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
499	128	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
500	128	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
501	128	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
502	128	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
503	128	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
504	128	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
505	129	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
506	129	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
507	129	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
508	129	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
509	129	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
510	129	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
511	129	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
512	129	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
513	129	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
514	129	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
515	129	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
516	129	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
517	129	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
518	129	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
519	129	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
520	129	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
521	129	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
522	129	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
523	129	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
524	130	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
525	130	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
526	130	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
527	130	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
528	130	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
529	130	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
530	130	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
531	130	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
532	130	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
533	130	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
534	130	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
535	130	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
536	130	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
537	130	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
538	130	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
539	130	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
540	130	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
541	130	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
542	130	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
543	131	17	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
544	131	18	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
545	131	19	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
546	131	20	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
547	131	21	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
548	131	22	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
549	131	23	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
550	131	24	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
551	131	25	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
552	131	26	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
553	131	27	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
554	131	28	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
555	131	29	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
556	131	30	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
557	131	31	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
558	131	32	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
559	131	33	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
560	131	34	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
561	131	35	1	ACTIVE	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: export_logs; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.export_logs (export_id, user_id, table_exported, format, exported_at) FROM stdin;
\.


--
-- Data for Name: grade_history; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.grade_history (history_id, grade_id, changed_by, old_final_mark, new_final_mark, change_reason, changed_at) FROM stdin;
\.


--
-- Data for Name: grade_submission_requests; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.grade_submission_requests (id, teacher_id, module_id, semester, deadline, status, created_by, created_at, completed_at) FROM stdin;
\.


--
-- Data for Name: grades; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.grades (grade_id, student_id, module_id, midterm_mark, assiduity_mark, final_exam_mark, oral_rattrapage, written_rattrapage, year_id, updated_at, is_deleted, final_mark, created_at, deleted_at, deleted_by, semester) FROM stdin;
2	100	1	17.37	17.00	16.47	\N	\N	1	2026-05-18 16:52:29.605905	f	16.88	2026-05-18 16:52:29.605905	\N	\N	1
3	100	2	16.34	15.08	13.02	\N	\N	1	2026-05-18 16:52:29.605905	f	14.29	2026-05-18 16:52:29.605905	\N	\N	1
4	100	3	15.23	12.22	10.68	\N	\N	1	2026-05-18 16:52:29.605905	f	12.21	2026-05-18 16:52:29.605905	\N	\N	1
5	100	4	13.44	18.97	11.61	\N	\N	1	2026-05-18 16:52:29.605905	f	13.49	2026-05-18 16:52:29.605905	\N	\N	1
6	100	5	17.01	13.58	11.69	\N	\N	1	2026-05-18 16:52:29.605905	f	13.39	2026-05-18 16:52:29.605905	\N	\N	1
7	100	6	17.27	17.03	12.81	\N	\N	1	2026-05-18 16:52:29.605905	f	14.66	2026-05-18 16:52:29.605905	\N	\N	1
8	100	7	15.05	15.37	14.60	\N	\N	1	2026-05-18 16:52:29.605905	f	15.03	2026-05-18 16:52:29.605905	\N	\N	1
9	100	8	14.33	18.60	12.31	\N	\N	1	2026-05-18 16:52:29.605905	f	14.03	2026-05-18 16:52:29.605905	\N	\N	1
10	101	1	14.39	15.61	14.22	\N	\N	1	2026-05-18 16:52:29.605905	f	14.71	2026-05-18 16:52:29.605905	\N	\N	1
11	101	2	12.22	16.03	13.59	\N	\N	1	2026-05-18 16:52:29.605905	f	13.96	2026-05-18 16:52:29.605905	\N	\N	1
12	101	3	16.78	18.29	17.42	\N	\N	1	2026-05-18 16:52:29.605905	f	17.53	2026-05-18 16:52:29.605905	\N	\N	1
13	101	4	12.15	15.93	12.59	\N	\N	1	2026-05-18 16:52:29.605905	f	13.33	2026-05-18 16:52:29.605905	\N	\N	1
14	101	5	17.53	15.28	14.74	\N	\N	1	2026-05-18 16:52:29.605905	f	15.59	2026-05-18 16:52:29.605905	\N	\N	1
15	101	6	11.92	17.73	11.62	\N	\N	1	2026-05-18 16:52:29.605905	f	12.99	2026-05-18 16:52:29.605905	\N	\N	1
16	101	7	16.35	12.11	15.57	\N	\N	1	2026-05-18 16:52:29.605905	f	15.35	2026-05-18 16:52:29.605905	\N	\N	1
17	101	8	15.01	18.89	16.04	\N	\N	1	2026-05-18 16:52:29.605905	f	16.45	2026-05-18 16:52:29.605905	\N	\N	1
18	102	1	12.02	18.14	14.19	\N	\N	1	2026-05-18 16:52:29.605905	f	14.62	2026-05-18 16:52:29.605905	\N	\N	1
19	102	2	15.01	16.34	15.36	\N	\N	1	2026-05-18 16:52:29.605905	f	15.63	2026-05-18 16:52:29.605905	\N	\N	1
20	102	3	13.06	12.77	13.84	\N	\N	1	2026-05-18 16:52:29.605905	f	13.76	2026-05-18 16:52:29.605905	\N	\N	1
21	102	4	16.64	19.00	13.79	\N	\N	1	2026-05-18 16:52:29.605905	f	15.44	2026-05-18 16:52:29.605905	\N	\N	1
22	102	5	13.96	13.87	11.19	\N	\N	1	2026-05-18 16:52:29.605905	f	12.53	2026-05-18 16:52:29.605905	\N	\N	1
23	102	6	15.09	18.13	10.10	\N	\N	1	2026-05-18 16:52:29.605905	f	12.78	2026-05-18 16:52:29.605905	\N	\N	1
24	102	7	12.82	16.17	16.69	\N	\N	1	2026-05-18 16:52:29.605905	f	15.97	2026-05-18 16:52:29.605905	\N	\N	1
25	102	8	15.31	16.93	15.42	\N	\N	1	2026-05-18 16:52:29.605905	f	15.82	2026-05-18 16:52:29.605905	\N	\N	1
26	103	1	16.21	17.75	13.29	\N	\N	1	2026-05-18 16:52:29.605905	f	14.86	2026-05-18 16:52:29.605905	\N	\N	1
27	103	2	14.41	17.72	13.35	\N	\N	1	2026-05-18 16:52:29.605905	f	14.53	2026-05-18 16:52:29.605905	\N	\N	1
28	103	3	15.79	13.17	11.03	\N	\N	1	2026-05-18 16:52:29.605905	f	12.68	2026-05-18 16:52:29.605905	\N	\N	1
29	103	4	15.79	16.44	12.78	\N	\N	1	2026-05-18 16:52:29.605905	f	14.26	2026-05-18 16:52:29.605905	\N	\N	1
30	103	5	13.77	13.12	14.38	\N	\N	1	2026-05-18 16:52:29.605905	f	14.28	2026-05-18 16:52:29.605905	\N	\N	1
31	103	6	15.33	13.05	10.68	\N	\N	1	2026-05-18 16:52:29.605905	f	12.36	2026-05-18 16:52:29.605905	\N	\N	1
32	103	7	13.53	16.35	10.27	\N	\N	1	2026-05-18 16:52:29.605905	f	12.28	2026-05-18 16:52:29.605905	\N	\N	1
33	103	8	16.93	14.95	10.94	\N	\N	1	2026-05-18 16:52:29.605905	f	13.14	2026-05-18 16:52:29.605905	\N	\N	1
34	104	1	14.93	15.55	15.25	\N	\N	1	2026-05-18 16:52:29.605905	f	15.42	2026-05-18 16:52:29.605905	\N	\N	1
35	104	2	12.02	12.43	15.90	\N	\N	1	2026-05-18 16:52:29.605905	f	14.73	2026-05-18 16:52:29.605905	\N	\N	1
36	104	3	12.17	17.13	14.23	\N	\N	1	2026-05-18 16:52:29.605905	f	14.51	2026-05-18 16:52:29.605905	\N	\N	1
37	104	4	11.67	18.70	17.86	\N	\N	1	2026-05-18 16:52:29.605905	f	16.84	2026-05-18 16:52:29.605905	\N	\N	1
38	104	5	15.01	18.77	16.34	\N	\N	1	2026-05-18 16:52:29.605905	f	16.61	2026-05-18 16:52:29.605905	\N	\N	1
39	104	6	15.32	18.33	17.02	\N	\N	1	2026-05-18 16:52:29.605905	f	17.01	2026-05-18 16:52:29.605905	\N	\N	1
40	104	7	16.56	12.23	14.23	\N	\N	1	2026-05-18 16:52:29.605905	f	14.61	2026-05-18 16:52:29.605905	\N	\N	1
41	104	8	13.86	14.85	11.12	\N	\N	1	2026-05-18 16:52:29.605905	f	12.62	2026-05-18 16:52:29.605905	\N	\N	1
42	105	1	13.05	16.94	15.85	\N	\N	1	2026-05-18 16:52:29.605905	f	15.63	2026-05-18 16:52:29.605905	\N	\N	1
43	105	2	11.56	13.14	10.24	\N	\N	1	2026-05-18 16:52:29.605905	f	11.36	2026-05-18 16:52:29.605905	\N	\N	1
44	105	3	12.03	12.89	13.97	\N	\N	1	2026-05-18 16:52:29.605905	f	13.65	2026-05-18 16:52:29.605905	\N	\N	1
45	105	4	11.00	18.50	12.24	\N	\N	1	2026-05-18 16:52:29.605905	f	13.30	2026-05-18 16:52:29.605905	\N	\N	1
46	105	5	15.67	15.27	12.21	\N	\N	1	2026-05-18 16:52:29.605905	f	13.70	2026-05-18 16:52:29.605905	\N	\N	1
47	105	6	11.43	14.64	10.80	\N	\N	1	2026-05-18 16:52:29.605905	f	11.91	2026-05-18 16:52:29.605905	\N	\N	1
48	105	7	13.28	17.58	11.23	\N	\N	1	2026-05-18 16:52:29.605905	f	13.01	2026-05-18 16:52:29.605905	\N	\N	1
49	105	8	12.22	14.10	14.75	\N	\N	1	2026-05-18 16:52:29.605905	f	14.35	2026-05-18 16:52:29.605905	\N	\N	1
50	106	1	14.55	16.88	13.90	\N	\N	1	2026-05-18 16:52:29.605905	f	14.75	2026-05-18 16:52:29.605905	\N	\N	1
51	106	2	17.22	12.74	14.88	\N	\N	1	2026-05-18 16:52:29.605905	f	15.21	2026-05-18 16:52:29.605905	\N	\N	1
52	106	3	11.20	17.45	11.74	\N	\N	1	2026-05-18 16:52:29.605905	f	12.88	2026-05-18 16:52:29.605905	\N	\N	1
53	106	4	11.58	17.03	10.02	\N	\N	1	2026-05-18 16:52:29.605905	f	11.85	2026-05-18 16:52:29.605905	\N	\N	1
54	106	5	14.96	17.88	14.00	\N	\N	1	2026-05-18 16:52:29.605905	f	15.05	2026-05-18 16:52:29.605905	\N	\N	1
55	106	6	13.12	13.20	16.02	\N	\N	1	2026-05-18 16:52:29.605905	f	15.15	2026-05-18 16:52:29.605905	\N	\N	1
56	106	7	11.85	18.51	17.72	\N	\N	1	2026-05-18 16:52:29.605905	f	16.76	2026-05-18 16:52:29.605905	\N	\N	1
57	106	8	14.25	12.63	14.79	\N	\N	1	2026-05-18 16:52:29.605905	f	14.54	2026-05-18 16:52:29.605905	\N	\N	1
58	107	1	15.09	12.92	12.62	\N	\N	1	2026-05-18 16:52:29.605905	f	13.46	2026-05-18 16:52:29.605905	\N	\N	1
59	107	2	16.01	17.49	15.07	\N	\N	1	2026-05-18 16:52:29.605905	f	15.84	2026-05-18 16:52:29.605905	\N	\N	1
60	107	3	17.79	13.33	15.65	\N	\N	1	2026-05-18 16:52:29.605905	f	15.88	2026-05-18 16:52:29.605905	\N	\N	1
61	107	4	11.11	16.92	14.01	\N	\N	1	2026-05-18 16:52:29.605905	f	14.14	2026-05-18 16:52:29.605905	\N	\N	1
62	107	5	16.17	16.55	11.82	\N	\N	1	2026-05-18 16:52:29.605905	f	13.77	2026-05-18 16:52:29.605905	\N	\N	1
63	107	6	12.96	18.40	14.21	\N	\N	1	2026-05-18 16:52:29.605905	f	14.86	2026-05-18 16:52:29.605905	\N	\N	1
64	107	7	11.77	15.02	15.14	\N	\N	1	2026-05-18 16:52:29.605905	f	14.64	2026-05-18 16:52:29.605905	\N	\N	1
65	107	8	15.76	14.18	12.34	\N	\N	1	2026-05-18 16:52:29.605905	f	13.62	2026-05-18 16:52:29.605905	\N	\N	1
66	108	1	15.53	12.49	13.31	\N	\N	1	2026-05-18 16:52:29.605905	f	13.89	2026-05-18 16:52:29.605905	\N	\N	1
67	108	2	12.32	13.64	14.41	\N	\N	1	2026-05-18 16:52:29.605905	f	14.09	2026-05-18 16:52:29.605905	\N	\N	1
68	108	3	11.24	17.83	14.25	\N	\N	1	2026-05-18 16:52:29.605905	f	14.45	2026-05-18 16:52:29.605905	\N	\N	1
69	108	4	15.41	18.36	14.83	\N	\N	1	2026-05-18 16:52:29.605905	f	15.72	2026-05-18 16:52:29.605905	\N	\N	1
70	108	5	15.04	15.90	16.37	\N	\N	1	2026-05-18 16:52:29.605905	f	16.17	2026-05-18 16:52:29.605905	\N	\N	1
71	108	6	11.83	18.48	10.07	\N	\N	1	2026-05-18 16:52:29.605905	f	12.16	2026-05-18 16:52:29.605905	\N	\N	1
72	108	7	11.35	17.01	10.65	\N	\N	1	2026-05-18 16:52:29.605905	f	12.18	2026-05-18 16:52:29.605905	\N	\N	1
73	108	8	12.44	17.83	13.24	\N	\N	1	2026-05-18 16:52:29.605905	f	14.08	2026-05-18 16:52:29.605905	\N	\N	1
74	109	1	12.23	16.35	16.42	\N	\N	1	2026-05-18 16:52:29.605905	f	15.71	2026-05-18 16:52:29.605905	\N	\N	1
75	109	2	11.74	18.93	15.23	\N	\N	1	2026-05-18 16:52:29.605905	f	15.31	2026-05-18 16:52:29.605905	\N	\N	1
76	109	3	17.06	17.35	12.30	\N	\N	1	2026-05-18 16:52:29.605905	f	14.37	2026-05-18 16:52:29.605905	\N	\N	1
77	109	4	11.13	14.77	10.72	\N	\N	1	2026-05-18 16:52:29.605905	f	11.82	2026-05-18 16:52:29.605905	\N	\N	1
78	109	5	14.34	18.30	15.90	\N	\N	1	2026-05-18 16:52:29.605905	f	16.14	2026-05-18 16:52:29.605905	\N	\N	1
79	109	6	14.44	12.41	16.45	\N	\N	1	2026-05-18 16:52:29.605905	f	15.54	2026-05-18 16:52:29.605905	\N	\N	1
80	109	7	12.51	15.82	13.65	\N	\N	1	2026-05-18 16:52:29.605905	f	14.02	2026-05-18 16:52:29.605905	\N	\N	1
81	109	8	14.41	12.91	10.99	\N	\N	1	2026-05-18 16:52:29.605905	f	12.34	2026-05-18 16:52:29.605905	\N	\N	1
82	110	1	12.57	17.71	17.95	\N	\N	1	2026-05-18 16:52:29.605905	f	16.92	2026-05-18 16:52:29.605905	\N	\N	1
83	110	2	14.00	17.39	14.60	\N	\N	1	2026-05-18 16:52:29.605905	f	15.14	2026-05-18 16:52:29.605905	\N	\N	1
84	110	3	17.81	15.46	11.33	\N	\N	1	2026-05-18 16:52:29.605905	f	13.63	2026-05-18 16:52:29.605905	\N	\N	1
85	110	4	15.72	17.69	14.33	\N	\N	1	2026-05-18 16:52:29.605905	f	15.37	2026-05-18 16:52:29.605905	\N	\N	1
86	110	5	12.27	17.21	15.57	\N	\N	1	2026-05-18 16:52:29.605905	f	15.35	2026-05-18 16:52:29.605905	\N	\N	1
87	110	6	16.11	17.05	13.64	\N	\N	1	2026-05-18 16:52:29.605905	f	14.93	2026-05-18 16:52:29.605905	\N	\N	1
88	110	7	12.15	15.40	14.45	\N	\N	1	2026-05-18 16:52:29.605905	f	14.36	2026-05-18 16:52:29.605905	\N	\N	1
89	110	8	16.10	12.13	16.45	\N	\N	1	2026-05-18 16:52:29.605905	f	15.83	2026-05-18 16:52:29.605905	\N	\N	1
90	111	1	14.28	14.98	12.30	\N	\N	1	2026-05-18 16:52:29.605905	f	13.43	2026-05-18 16:52:29.605905	\N	\N	1
91	111	2	17.34	14.96	16.04	\N	\N	1	2026-05-18 16:52:29.605905	f	16.29	2026-05-18 16:52:29.605905	\N	\N	1
92	111	3	16.28	18.35	14.67	\N	\N	1	2026-05-18 16:52:29.605905	f	15.79	2026-05-18 16:52:29.605905	\N	\N	1
93	111	4	13.82	14.25	11.54	\N	\N	1	2026-05-18 16:52:29.605905	f	12.77	2026-05-18 16:52:29.605905	\N	\N	1
94	111	5	12.75	16.04	15.25	\N	\N	1	2026-05-18 16:52:29.605905	f	15.07	2026-05-18 16:52:29.605905	\N	\N	1
95	111	6	17.95	14.21	14.11	\N	\N	1	2026-05-18 16:52:29.605905	f	15.13	2026-05-18 16:52:29.605905	\N	\N	1
96	111	7	13.89	18.21	10.30	\N	\N	1	2026-05-18 16:52:29.605905	f	12.67	2026-05-18 16:52:29.605905	\N	\N	1
97	111	8	14.01	13.79	17.57	\N	\N	1	2026-05-18 16:52:29.605905	f	16.35	2026-05-18 16:52:29.605905	\N	\N	1
98	112	1	14.47	13.89	13.00	\N	\N	1	2026-05-18 16:52:29.605905	f	13.72	2026-05-18 16:52:29.605905	\N	\N	1
99	112	2	11.37	12.52	17.17	\N	\N	1	2026-05-18 16:52:29.605905	f	15.38	2026-05-18 16:52:29.605905	\N	\N	1
100	112	3	13.19	17.16	11.39	\N	\N	1	2026-05-18 16:52:29.605905	f	13.02	2026-05-18 16:52:29.605905	\N	\N	1
101	112	4	13.08	16.20	14.09	\N	\N	1	2026-05-18 16:52:29.605905	f	14.46	2026-05-18 16:52:29.605905	\N	\N	1
102	112	5	15.72	13.74	15.21	\N	\N	1	2026-05-18 16:52:29.605905	f	15.27	2026-05-18 16:52:29.605905	\N	\N	1
103	112	6	13.58	16.84	14.65	\N	\N	1	2026-05-18 16:52:29.605905	f	15.00	2026-05-18 16:52:29.605905	\N	\N	1
104	112	7	11.38	15.67	14.81	\N	\N	1	2026-05-18 16:52:29.605905	f	14.47	2026-05-18 16:52:29.605905	\N	\N	1
105	112	8	14.77	12.12	16.73	\N	\N	1	2026-05-18 16:52:29.605905	f	15.73	2026-05-18 16:52:29.605905	\N	\N	1
106	113	1	14.79	18.52	15.07	\N	\N	1	2026-05-18 16:52:29.605905	f	15.76	2026-05-18 16:52:29.605905	\N	\N	1
107	113	2	13.71	17.57	13.55	\N	\N	1	2026-05-18 16:52:29.605905	f	14.48	2026-05-18 16:52:29.605905	\N	\N	1
108	113	3	13.00	13.87	10.54	\N	\N	1	2026-05-18 16:52:29.605905	f	11.94	2026-05-18 16:52:29.605905	\N	\N	1
109	113	4	16.38	12.79	15.78	\N	\N	1	2026-05-18 16:52:29.605905	f	15.59	2026-05-18 16:52:29.605905	\N	\N	1
110	113	5	17.74	16.44	14.52	\N	\N	1	2026-05-18 16:52:29.605905	f	15.69	2026-05-18 16:52:29.605905	\N	\N	1
111	113	6	16.54	16.70	13.03	\N	\N	1	2026-05-18 16:52:29.605905	f	14.60	2026-05-18 16:52:29.605905	\N	\N	1
112	113	7	17.44	16.37	15.20	\N	\N	1	2026-05-18 16:52:29.605905	f	16.03	2026-05-18 16:52:29.605905	\N	\N	1
113	113	8	16.64	16.40	14.17	\N	\N	1	2026-05-18 16:52:29.605905	f	15.25	2026-05-18 16:52:29.605905	\N	\N	1
114	114	1	15.40	14.18	15.08	\N	\N	1	2026-05-18 16:52:29.605905	f	15.20	2026-05-18 16:52:29.605905	\N	\N	1
115	114	2	13.29	18.96	16.11	\N	\N	1	2026-05-18 16:52:29.605905	f	16.16	2026-05-18 16:52:29.605905	\N	\N	1
116	114	3	16.13	17.62	15.54	\N	\N	1	2026-05-18 16:52:29.605905	f	16.17	2026-05-18 16:52:29.605905	\N	\N	1
117	114	4	14.62	15.65	14.10	\N	\N	1	2026-05-18 16:52:29.605905	f	14.69	2026-05-18 16:52:29.605905	\N	\N	1
118	114	5	13.22	17.52	16.58	\N	\N	1	2026-05-18 16:52:29.605905	f	16.20	2026-05-18 16:52:29.605905	\N	\N	1
119	114	6	12.58	18.90	10.95	\N	\N	1	2026-05-18 16:52:29.605905	f	12.91	2026-05-18 16:52:29.605905	\N	\N	1
120	114	7	15.46	12.42	14.04	\N	\N	1	2026-05-18 16:52:29.605905	f	14.30	2026-05-18 16:52:29.605905	\N	\N	1
121	114	8	13.66	16.34	15.38	\N	\N	1	2026-05-18 16:52:29.605905	f	15.37	2026-05-18 16:52:29.605905	\N	\N	1
122	115	1	13.79	16.90	17.95	\N	\N	1	2026-05-18 16:52:29.605905	f	17.03	2026-05-18 16:52:29.605905	\N	\N	1
123	115	2	11.08	16.79	16.61	\N	\N	1	2026-05-18 16:52:29.605905	f	15.67	2026-05-18 16:52:29.605905	\N	\N	1
124	115	3	12.96	15.70	13.53	\N	\N	1	2026-05-18 16:52:29.605905	f	14.02	2026-05-18 16:52:29.605905	\N	\N	1
125	115	4	15.79	12.55	11.37	\N	\N	1	2026-05-18 16:52:29.605905	f	12.79	2026-05-18 16:52:29.605905	\N	\N	1
126	115	5	17.59	15.12	16.47	\N	\N	1	2026-05-18 16:52:29.605905	f	16.62	2026-05-18 16:52:29.605905	\N	\N	1
127	115	6	12.25	15.32	16.25	\N	\N	1	2026-05-18 16:52:29.605905	f	15.45	2026-05-18 16:52:29.605905	\N	\N	1
128	115	7	13.33	16.99	14.86	\N	\N	1	2026-05-18 16:52:29.605905	f	15.10	2026-05-18 16:52:29.605905	\N	\N	1
129	115	8	15.10	16.38	15.58	\N	\N	1	2026-05-18 16:52:29.605905	f	15.79	2026-05-18 16:52:29.605905	\N	\N	1
130	100	9	13.64	12.07	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.46	2026-05-18 16:52:29.605905	\N	\N	2
131	100	10	12.13	13.20	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.34	2026-05-18 16:52:29.605905	\N	\N	2
132	100	11	12.87	14.78	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.74	2026-05-18 16:52:29.605905	\N	\N	2
133	100	12	12.17	11.11	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.01	2026-05-18 16:52:29.605905	\N	\N	2
134	100	13	16.61	13.02	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.21	2026-05-18 16:52:29.605905	\N	\N	2
135	100	14	14.31	12.05	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.59	2026-05-18 16:52:29.605905	\N	\N	2
136	100	15	10.06	12.49	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.81	2026-05-18 16:52:29.605905	\N	\N	2
137	100	16	16.75	17.93	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.02	2026-05-18 16:52:29.605905	\N	\N	2
138	101	9	12.64	16.86	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.03	2026-05-18 16:52:29.605905	\N	\N	2
139	101	10	17.98	14.78	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.76	2026-05-18 16:52:29.605905	\N	\N	2
140	101	11	15.36	15.60	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.37	2026-05-18 16:52:29.605905	\N	\N	2
141	101	12	10.23	13.47	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.00	2026-05-18 16:52:29.605905	\N	\N	2
142	101	13	12.53	15.05	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.71	2026-05-18 16:52:29.605905	\N	\N	2
143	101	14	12.08	14.62	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.56	2026-05-18 16:52:29.605905	\N	\N	2
144	101	15	11.09	11.89	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.92	2026-05-18 16:52:29.605905	\N	\N	2
145	101	16	12.65	18.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.31	2026-05-18 16:52:29.605905	\N	\N	2
146	102	9	11.59	17.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.84	2026-05-18 16:52:29.605905	\N	\N	2
147	102	10	15.29	13.54	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.02	2026-05-18 16:52:29.605905	\N	\N	2
148	102	11	10.87	12.34	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.95	2026-05-18 16:52:29.605905	\N	\N	2
149	102	12	13.65	14.17	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.80	2026-05-18 16:52:29.605905	\N	\N	2
150	102	13	16.41	14.68	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.43	2026-05-18 16:52:29.605905	\N	\N	2
151	102	14	10.64	11.28	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.73	2026-05-18 16:52:29.605905	\N	\N	2
152	102	15	12.46	17.49	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.09	2026-05-18 16:52:29.605905	\N	\N	2
153	102	16	13.45	14.07	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.74	2026-05-18 16:52:29.605905	\N	\N	2
154	103	9	10.15	13.10	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.93	2026-05-18 16:52:29.605905	\N	\N	2
155	103	10	10.51	11.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.78	2026-05-18 16:52:29.605905	\N	\N	2
156	103	11	17.17	12.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.16	2026-05-18 16:52:29.605905	\N	\N	2
157	103	12	13.06	13.18	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.52	2026-05-18 16:52:29.605905	\N	\N	2
158	103	13	15.01	13.37	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.94	2026-05-18 16:52:29.605905	\N	\N	2
159	103	14	15.20	11.48	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.68	2026-05-18 16:52:29.605905	\N	\N	2
160	103	15	16.60	12.41	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.11	2026-05-18 16:52:29.605905	\N	\N	2
161	103	16	15.11	12.15	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.77	2026-05-18 16:52:29.605905	\N	\N	2
162	104	9	13.17	17.51	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.24	2026-05-18 16:52:29.605905	\N	\N	2
163	104	10	10.12	12.58	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.84	2026-05-18 16:52:29.605905	\N	\N	2
164	104	11	16.55	15.20	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.54	2026-05-18 16:52:29.605905	\N	\N	2
165	104	12	10.13	16.15	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.41	2026-05-18 16:52:29.605905	\N	\N	2
166	104	13	10.67	11.62	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.79	2026-05-18 16:52:29.605905	\N	\N	2
167	104	14	17.40	18.26	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.20	2026-05-18 16:52:29.605905	\N	\N	2
168	104	15	15.63	18.59	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.90	2026-05-18 16:52:29.605905	\N	\N	2
169	104	16	10.99	12.18	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.95	2026-05-18 16:52:29.605905	\N	\N	2
170	105	9	11.26	17.47	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.85	2026-05-18 16:52:29.605905	\N	\N	2
171	105	10	15.80	18.52	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.92	2026-05-18 16:52:29.605905	\N	\N	2
172	105	11	12.34	17.98	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.14	2026-05-18 16:52:29.605905	\N	\N	2
173	105	12	17.96	18.29	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.32	2026-05-18 16:52:29.605905	\N	\N	2
174	105	13	13.03	17.17	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.15	2026-05-18 16:52:29.605905	\N	\N	2
175	105	14	15.91	11.99	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.90	2026-05-18 16:52:29.605905	\N	\N	2
176	105	15	12.93	16.88	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.09	2026-05-18 16:52:29.605905	\N	\N	2
177	105	16	17.36	11.46	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.11	2026-05-18 16:52:29.605905	\N	\N	2
178	106	9	17.28	12.36	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.23	2026-05-18 16:52:29.605905	\N	\N	2
179	106	10	12.37	11.59	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.13	2026-05-18 16:52:29.605905	\N	\N	2
180	106	11	16.87	13.36	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.31	2026-05-18 16:52:29.605905	\N	\N	2
181	106	12	14.98	11.26	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.60	2026-05-18 16:52:29.605905	\N	\N	2
182	106	13	13.15	16.19	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.02	2026-05-18 16:52:29.605905	\N	\N	2
183	106	14	13.06	18.44	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.36	2026-05-18 16:52:29.605905	\N	\N	2
184	106	15	17.14	11.93	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.14	2026-05-18 16:52:29.605905	\N	\N	2
185	106	16	10.58	11.07	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.69	2026-05-18 16:52:29.605905	\N	\N	2
186	107	9	13.37	11.39	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.30	2026-05-18 16:52:29.605905	\N	\N	2
187	107	10	10.69	11.19	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.73	2026-05-18 16:52:29.605905	\N	\N	2
188	107	11	16.24	16.95	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.76	2026-05-18 16:52:29.605905	\N	\N	2
189	107	12	12.25	12.77	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.29	2026-05-18 16:52:29.605905	\N	\N	2
190	107	13	11.84	18.97	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.20	2026-05-18 16:52:29.605905	\N	\N	2
191	107	14	16.52	13.77	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.31	2026-05-18 16:52:29.605905	\N	\N	2
192	107	15	17.90	15.15	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.80	2026-05-18 16:52:29.605905	\N	\N	2
193	107	16	14.27	17.84	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.51	2026-05-18 16:52:29.605905	\N	\N	2
194	108	9	16.30	11.89	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.96	2026-05-18 16:52:29.605905	\N	\N	2
195	108	10	14.18	18.10	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.53	2026-05-18 16:52:29.605905	\N	\N	2
196	108	11	15.75	13.15	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.05	2026-05-18 16:52:29.605905	\N	\N	2
197	108	12	13.99	17.47	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.39	2026-05-18 16:52:29.605905	\N	\N	2
198	108	13	12.85	13.67	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.56	2026-05-18 16:52:29.605905	\N	\N	2
199	108	14	15.22	15.80	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.37	2026-05-18 16:52:29.605905	\N	\N	2
200	108	15	15.73	11.29	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.75	2026-05-18 16:52:29.605905	\N	\N	2
201	108	16	10.43	14.87	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.27	2026-05-18 16:52:29.605905	\N	\N	2
202	109	9	14.25	15.39	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.11	2026-05-18 16:52:29.605905	\N	\N	2
203	109	10	11.74	13.22	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.26	2026-05-18 16:52:29.605905	\N	\N	2
204	109	11	12.97	11.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.26	2026-05-18 16:52:29.605905	\N	\N	2
205	109	12	15.70	15.17	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.37	2026-05-18 16:52:29.605905	\N	\N	2
206	109	13	16.92	17.62	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.00	2026-05-18 16:52:29.605905	\N	\N	2
207	109	14	16.75	13.54	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.32	2026-05-18 16:52:29.605905	\N	\N	2
208	109	15	17.43	17.29	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.05	2026-05-18 16:52:29.605905	\N	\N	2
209	109	16	17.43	15.34	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.74	2026-05-18 16:52:29.605905	\N	\N	2
210	110	9	17.94	14.44	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.70	2026-05-18 16:52:29.605905	\N	\N	2
211	110	10	15.24	17.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.64	2026-05-18 16:52:29.605905	\N	\N	2
212	110	11	12.52	17.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.09	2026-05-18 16:52:29.605905	\N	\N	2
213	110	12	17.47	14.93	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.68	2026-05-18 16:52:29.605905	\N	\N	2
214	110	13	15.90	13.32	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.11	2026-05-18 16:52:29.605905	\N	\N	2
215	110	14	12.38	13.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.36	2026-05-18 16:52:29.605905	\N	\N	2
216	110	15	15.03	11.59	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.66	2026-05-18 16:52:29.605905	\N	\N	2
217	110	16	10.08	18.55	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.78	2026-05-18 16:52:29.605905	\N	\N	2
218	111	9	12.28	11.05	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.02	2026-05-18 16:52:29.605905	\N	\N	2
219	111	10	13.92	18.91	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.61	2026-05-18 16:52:29.605905	\N	\N	2
220	111	11	14.82	11.14	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.55	2026-05-18 16:52:29.605905	\N	\N	2
221	111	12	17.60	18.27	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.24	2026-05-18 16:52:29.605905	\N	\N	2
222	111	13	17.42	14.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.63	2026-05-18 16:52:29.605905	\N	\N	2
223	111	14	14.20	14.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.98	2026-05-18 16:52:29.605905	\N	\N	2
224	111	15	15.44	18.25	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.81	2026-05-18 16:52:29.605905	\N	\N	2
225	111	16	12.14	16.14	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.81	2026-05-18 16:52:29.605905	\N	\N	2
226	112	9	13.41	18.35	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.42	2026-05-18 16:52:29.605905	\N	\N	2
227	112	10	14.82	15.05	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.17	2026-05-18 16:52:29.605905	\N	\N	2
228	112	11	16.71	12.72	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.18	2026-05-18 16:52:29.605905	\N	\N	2
229	112	12	10.48	11.40	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.72	2026-05-18 16:52:29.605905	\N	\N	2
230	112	13	16.59	11.89	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.02	2026-05-18 16:52:29.605905	\N	\N	2
231	112	14	12.09	16.94	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.93	2026-05-18 16:52:29.605905	\N	\N	2
232	112	15	15.88	16.13	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.56	2026-05-18 16:52:29.605905	\N	\N	2
233	112	16	13.65	13.33	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.66	2026-05-18 16:52:29.605905	\N	\N	2
234	113	9	17.27	18.33	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.19	2026-05-18 16:52:29.605905	\N	\N	2
235	113	10	10.58	14.99	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.31	2026-05-18 16:52:29.605905	\N	\N	2
236	113	11	13.41	18.51	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.44	2026-05-18 16:52:29.605905	\N	\N	2
237	113	12	11.51	18.51	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.06	2026-05-18 16:52:29.605905	\N	\N	2
238	113	13	16.26	14.25	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.33	2026-05-18 16:52:29.605905	\N	\N	2
239	113	14	10.30	14.21	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.13	2026-05-18 16:52:29.605905	\N	\N	2
240	113	15	14.35	18.37	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.61	2026-05-18 16:52:29.605905	\N	\N	2
241	113	16	13.52	18.85	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.52	2026-05-18 16:52:29.605905	\N	\N	2
242	114	9	11.18	15.12	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.46	2026-05-18 16:52:29.605905	\N	\N	2
243	114	10	11.31	14.97	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.46	2026-05-18 16:52:29.605905	\N	\N	2
244	114	11	10.21	18.44	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.79	2026-05-18 16:52:29.605905	\N	\N	2
245	114	12	10.77	17.18	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.70	2026-05-18 16:52:29.605905	\N	\N	2
246	114	13	10.26	15.97	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.41	2026-05-18 16:52:29.605905	\N	\N	2
247	114	14	11.32	18.94	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.09	2026-05-18 16:52:29.605905	\N	\N	2
248	114	15	16.82	17.40	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.95	2026-05-18 16:52:29.605905	\N	\N	2
249	114	16	12.93	18.98	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.42	2026-05-18 16:52:29.605905	\N	\N	2
250	115	9	17.51	18.61	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.28	2026-05-18 16:52:29.605905	\N	\N	2
251	115	10	13.29	11.86	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.36	2026-05-18 16:52:29.605905	\N	\N	2
252	115	11	15.80	16.15	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.54	2026-05-18 16:52:29.605905	\N	\N	2
253	115	12	11.67	15.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.60	2026-05-18 16:52:29.605905	\N	\N	2
254	115	13	12.07	16.95	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.93	2026-05-18 16:52:29.605905	\N	\N	2
255	115	14	13.81	16.30	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.17	2026-05-18 16:52:29.605905	\N	\N	2
256	115	15	12.59	16.30	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.93	2026-05-18 16:52:29.605905	\N	\N	2
257	115	16	17.60	15.60	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.82	2026-05-18 16:52:29.605905	\N	\N	2
258	116	17	16.79	17.47	17.45	\N	\N	1	2026-05-18 16:52:29.605905	f	17.42	2026-05-18 16:52:29.605905	\N	\N	1
259	116	18	14.53	12.15	15.59	\N	\N	1	2026-05-18 16:52:29.605905	f	15.00	2026-05-18 16:52:29.605905	\N	\N	1
260	116	19	16.36	15.98	15.89	\N	\N	1	2026-05-18 16:52:29.605905	f	16.16	2026-05-18 16:52:29.605905	\N	\N	1
261	116	20	16.17	12.08	12.20	\N	\N	1	2026-05-18 16:52:29.605905	f	13.29	2026-05-18 16:52:29.605905	\N	\N	1
262	116	21	11.67	11.87	12.23	\N	\N	1	2026-05-18 16:52:29.605905	f	12.37	2026-05-18 16:52:29.605905	\N	\N	1
263	116	22	11.83	12.72	14.91	\N	\N	1	2026-05-18 16:52:29.605905	f	14.15	2026-05-18 16:52:29.605905	\N	\N	1
264	116	23	14.16	14.86	16.20	\N	\N	1	2026-05-18 16:52:29.605905	f	15.73	2026-05-18 16:52:29.605905	\N	\N	1
265	116	24	14.59	13.08	13.45	\N	\N	1	2026-05-18 16:52:29.605905	f	13.88	2026-05-18 16:52:29.605905	\N	\N	1
266	116	25	16.29	12.65	14.88	\N	\N	1	2026-05-18 16:52:29.605905	f	15.01	2026-05-18 16:52:29.605905	\N	\N	1
267	116	26	11.20	17.86	14.05	\N	\N	1	2026-05-18 16:52:29.605905	f	14.33	2026-05-18 16:52:29.605905	\N	\N	1
268	116	27	10.10	11.54	13.08	\N	\N	1	2026-05-18 16:52:29.605905	f	12.51	2026-05-18 16:52:29.605905	\N	\N	1
269	117	17	12.23	15.26	16.78	\N	\N	1	2026-05-18 16:52:29.605905	f	15.76	2026-05-18 16:52:29.605905	\N	\N	1
270	117	18	11.55	14.93	9.57	\N	\N	1	2026-05-18 16:52:29.605905	f	11.24	2026-05-18 16:52:29.605905	\N	\N	1
271	117	19	13.74	16.98	17.65	\N	\N	1	2026-05-18 16:52:29.605905	f	16.85	2026-05-18 16:52:29.605905	\N	\N	1
272	117	20	10.51	17.37	16.64	\N	\N	1	2026-05-18 16:52:29.605905	f	15.67	2026-05-18 16:52:29.605905	\N	\N	1
273	117	21	15.52	17.29	17.01	\N	\N	1	2026-05-18 16:52:29.605905	f	16.88	2026-05-18 16:52:29.605905	\N	\N	1
274	117	22	11.77	12.01	17.20	\N	\N	1	2026-05-18 16:52:29.605905	f	15.40	2026-05-18 16:52:29.605905	\N	\N	1
275	117	23	11.43	13.07	10.90	\N	\N	1	2026-05-18 16:52:29.605905	f	11.72	2026-05-18 16:52:29.605905	\N	\N	1
276	117	24	14.37	18.85	17.23	\N	\N	1	2026-05-18 16:52:29.605905	f	17.03	2026-05-18 16:52:29.605905	\N	\N	1
277	117	25	15.54	12.74	16.75	\N	\N	1	2026-05-18 16:52:29.605905	f	16.00	2026-05-18 16:52:29.605905	\N	\N	1
278	117	26	17.16	11.30	10.60	\N	\N	1	2026-05-18 16:52:29.605905	f	12.40	2026-05-18 16:52:29.605905	\N	\N	1
279	117	27	17.23	17.30	15.07	\N	\N	1	2026-05-18 16:52:29.605905	f	16.06	2026-05-18 16:52:29.605905	\N	\N	1
280	118	17	13.21	17.75	16.99	\N	\N	1	2026-05-18 16:52:29.605905	f	16.48	2026-05-18 16:52:29.605905	\N	\N	1
281	118	18	15.29	16.84	12.15	\N	\N	1	2026-05-18 16:52:29.605905	f	13.84	2026-05-18 16:52:29.605905	\N	\N	1
282	118	19	15.88	14.25	13.99	\N	\N	1	2026-05-18 16:52:29.605905	f	14.65	2026-05-18 16:52:29.605905	\N	\N	1
283	118	20	13.28	16.16	11.82	\N	\N	1	2026-05-18 16:52:29.605905	f	13.13	2026-05-18 16:52:29.605905	\N	\N	1
284	118	21	15.93	11.08	16.83	\N	\N	1	2026-05-18 16:52:29.605905	f	15.86	2026-05-18 16:52:29.605905	\N	\N	1
285	118	22	15.51	14.72	13.68	\N	\N	1	2026-05-18 16:52:29.605905	f	14.47	2026-05-18 16:52:29.605905	\N	\N	1
286	118	23	14.52	12.95	17.47	\N	\N	1	2026-05-18 16:52:29.605905	f	16.26	2026-05-18 16:52:29.605905	\N	\N	1
287	118	24	13.62	12.26	11.99	\N	\N	1	2026-05-18 16:52:29.605905	f	12.68	2026-05-18 16:52:29.605905	\N	\N	1
288	118	25	10.51	15.13	16.84	\N	\N	1	2026-05-18 16:52:29.605905	f	15.43	2026-05-18 16:52:29.605905	\N	\N	1
289	118	26	17.06	13.62	11.45	\N	\N	1	2026-05-18 16:52:29.605905	f	13.26	2026-05-18 16:52:29.605905	\N	\N	1
290	118	27	16.42	15.27	17.08	\N	\N	1	2026-05-18 16:52:29.605905	f	16.78	2026-05-18 16:52:29.605905	\N	\N	1
291	119	17	10.72	17.43	17.59	\N	\N	1	2026-05-18 16:52:29.605905	f	16.29	2026-05-18 16:52:29.605905	\N	\N	1
292	119	18	15.94	14.34	12.85	\N	\N	1	2026-05-18 16:52:29.605905	f	13.99	2026-05-18 16:52:29.605905	\N	\N	1
293	119	19	14.07	11.02	17.40	\N	\N	1	2026-05-18 16:52:29.605905	f	15.82	2026-05-18 16:52:29.605905	\N	\N	1
294	119	20	16.03	11.92	15.95	\N	\N	1	2026-05-18 16:52:29.605905	f	15.48	2026-05-18 16:52:29.605905	\N	\N	1
295	119	21	10.16	14.40	17.46	\N	\N	1	2026-05-18 16:52:29.605905	f	15.61	2026-05-18 16:52:29.605905	\N	\N	1
296	119	22	12.46	15.85	13.87	\N	\N	1	2026-05-18 16:52:29.605905	f	14.15	2026-05-18 16:52:29.605905	\N	\N	1
297	119	23	11.53	12.99	12.58	\N	\N	1	2026-05-18 16:52:29.605905	f	12.73	2026-05-18 16:52:29.605905	\N	\N	1
298	119	24	15.43	16.99	17.00	\N	\N	1	2026-05-18 16:52:29.605905	f	16.80	2026-05-18 16:52:29.605905	\N	\N	1
299	119	25	12.09	17.82	9.58	\N	\N	1	2026-05-18 16:52:29.605905	f	11.82	2026-05-18 16:52:29.605905	\N	\N	1
300	119	26	14.93	15.05	16.27	\N	\N	1	2026-05-18 16:52:29.605905	f	15.96	2026-05-18 16:52:29.605905	\N	\N	1
301	119	27	17.26	11.91	9.57	\N	\N	1	2026-05-18 16:52:29.605905	f	11.90	2026-05-18 16:52:29.605905	\N	\N	1
302	120	17	13.35	11.85	12.45	\N	\N	1	2026-05-18 16:52:29.605905	f	12.84	2026-05-18 16:52:29.605905	\N	\N	1
303	120	18	11.91	11.84	17.05	\N	\N	1	2026-05-18 16:52:29.605905	f	15.31	2026-05-18 16:52:29.605905	\N	\N	1
304	120	19	15.35	16.25	10.63	\N	\N	1	2026-05-18 16:52:29.605905	f	12.85	2026-05-18 16:52:29.605905	\N	\N	1
305	120	20	17.87	17.46	14.62	\N	\N	1	2026-05-18 16:52:29.605905	f	15.94	2026-05-18 16:52:29.605905	\N	\N	1
306	120	21	14.50	11.46	16.11	\N	\N	1	2026-05-18 16:52:29.605905	f	15.20	2026-05-18 16:52:29.605905	\N	\N	1
307	120	22	10.43	13.20	14.01	\N	\N	1	2026-05-18 16:52:29.605905	f	13.40	2026-05-18 16:52:29.605905	\N	\N	1
308	120	23	14.64	13.67	13.21	\N	\N	1	2026-05-18 16:52:29.605905	f	13.84	2026-05-18 16:52:29.605905	\N	\N	1
309	120	24	14.42	13.08	10.27	\N	\N	1	2026-05-18 16:52:29.605905	f	11.94	2026-05-18 16:52:29.605905	\N	\N	1
310	120	25	11.95	16.27	10.86	\N	\N	1	2026-05-18 16:52:29.605905	f	12.31	2026-05-18 16:52:29.605905	\N	\N	1
311	120	26	14.71	18.72	15.60	\N	\N	1	2026-05-18 16:52:29.605905	f	16.10	2026-05-18 16:52:29.605905	\N	\N	1
312	120	27	12.26	13.35	9.37	\N	\N	1	2026-05-18 16:52:29.605905	f	11.01	2026-05-18 16:52:29.605905	\N	\N	1
313	121	17	11.01	18.56	16.24	\N	\N	1	2026-05-18 16:52:29.605905	f	15.72	2026-05-18 16:52:29.605905	\N	\N	1
314	121	18	11.91	15.25	14.24	\N	\N	1	2026-05-18 16:52:29.605905	f	14.17	2026-05-18 16:52:29.605905	\N	\N	1
315	121	19	12.67	16.37	9.31	\N	\N	1	2026-05-18 16:52:29.605905	f	11.54	2026-05-18 16:52:29.605905	\N	\N	1
316	121	20	17.07	15.73	15.87	\N	\N	1	2026-05-18 16:52:29.605905	f	16.25	2026-05-18 16:52:29.605905	\N	\N	1
317	121	21	10.77	17.80	17.59	\N	\N	1	2026-05-18 16:52:29.605905	f	16.36	2026-05-18 16:52:29.605905	\N	\N	1
318	121	22	10.64	11.02	14.00	\N	\N	1	2026-05-18 16:52:29.605905	f	13.09	2026-05-18 16:52:29.605905	\N	\N	1
319	121	23	14.15	16.82	11.36	\N	\N	1	2026-05-18 16:52:29.605905	f	13.14	2026-05-18 16:52:29.605905	\N	\N	1
320	121	24	16.88	14.86	9.98	\N	\N	1	2026-05-18 16:52:29.605905	f	12.54	2026-05-18 16:52:29.605905	\N	\N	1
321	121	25	15.45	18.12	13.87	\N	\N	1	2026-05-18 16:52:29.605905	f	15.11	2026-05-18 16:52:29.605905	\N	\N	1
322	121	26	11.45	16.75	10.80	\N	\N	1	2026-05-18 16:52:29.605905	f	12.25	2026-05-18 16:52:29.605905	\N	\N	1
323	121	27	13.83	15.13	10.54	\N	\N	1	2026-05-18 16:52:29.605905	f	12.31	2026-05-18 16:52:29.605905	\N	\N	1
324	122	17	17.93	15.77	9.26	\N	\N	1	2026-05-18 16:52:29.605905	f	12.47	2026-05-18 16:52:29.605905	\N	\N	1
325	122	18	15.30	14.34	13.64	\N	\N	1	2026-05-18 16:52:29.605905	f	14.34	2026-05-18 16:52:29.605905	\N	\N	1
326	122	19	14.15	18.98	15.54	\N	\N	1	2026-05-18 16:52:29.605905	f	15.99	2026-05-18 16:52:29.605905	\N	\N	1
327	122	20	11.94	17.81	17.70	\N	\N	1	2026-05-18 16:52:29.605905	f	16.66	2026-05-18 16:52:29.605905	\N	\N	1
328	122	21	14.92	17.58	12.99	\N	\N	1	2026-05-18 16:52:29.605905	f	14.39	2026-05-18 16:52:29.605905	\N	\N	1
329	122	22	11.23	12.06	15.97	\N	\N	1	2026-05-18 16:52:29.605905	f	14.56	2026-05-18 16:52:29.605905	\N	\N	1
330	122	23	12.96	14.65	12.42	\N	\N	1	2026-05-18 16:52:29.605905	f	13.19	2026-05-18 16:52:29.605905	\N	\N	1
331	122	24	13.90	18.52	17.17	\N	\N	1	2026-05-18 16:52:29.605905	f	16.85	2026-05-18 16:52:29.605905	\N	\N	1
332	122	25	13.20	13.45	13.71	\N	\N	1	2026-05-18 16:52:29.605905	f	13.82	2026-05-18 16:52:29.605905	\N	\N	1
333	122	26	17.29	17.55	9.55	\N	\N	1	2026-05-18 16:52:29.605905	f	12.80	2026-05-18 16:52:29.605905	\N	\N	1
334	122	27	17.27	11.14	15.96	\N	\N	1	2026-05-18 16:52:29.605905	f	15.61	2026-05-18 16:52:29.605905	\N	\N	1
335	123	17	13.36	12.21	13.13	\N	\N	1	2026-05-18 16:52:29.605905	f	13.30	2026-05-18 16:52:29.605905	\N	\N	1
336	123	18	14.90	18.87	17.21	\N	\N	1	2026-05-18 16:52:29.605905	f	17.13	2026-05-18 16:52:29.605905	\N	\N	1
337	123	19	15.76	17.62	14.84	\N	\N	1	2026-05-18 16:52:29.605905	f	15.68	2026-05-18 16:52:29.605905	\N	\N	1
338	123	20	12.41	12.34	14.39	\N	\N	1	2026-05-18 16:52:29.605905	f	13.89	2026-05-18 16:52:29.605905	\N	\N	1
339	123	21	17.89	15.88	15.09	\N	\N	1	2026-05-18 16:52:29.605905	f	15.97	2026-05-18 16:52:29.605905	\N	\N	1
340	123	22	11.81	18.72	17.10	\N	\N	1	2026-05-18 16:52:29.605905	f	16.42	2026-05-18 16:52:29.605905	\N	\N	1
341	123	23	14.41	13.85	15.73	\N	\N	1	2026-05-18 16:52:29.605905	f	15.34	2026-05-18 16:52:29.605905	\N	\N	1
342	123	24	17.02	12.49	12.39	\N	\N	1	2026-05-18 16:52:29.605905	f	13.64	2026-05-18 16:52:29.605905	\N	\N	1
343	123	25	15.27	13.46	10.25	\N	\N	1	2026-05-18 16:52:29.605905	f	12.16	2026-05-18 16:52:29.605905	\N	\N	1
344	123	26	12.82	12.27	16.71	\N	\N	1	2026-05-18 16:52:29.605905	f	15.35	2026-05-18 16:52:29.605905	\N	\N	1
345	123	27	14.50	13.68	16.16	\N	\N	1	2026-05-18 16:52:29.605905	f	15.58	2026-05-18 16:52:29.605905	\N	\N	1
346	124	17	17.36	17.20	14.77	\N	\N	1	2026-05-18 16:52:29.605905	f	15.89	2026-05-18 16:52:29.605905	\N	\N	1
347	124	18	17.42	17.61	15.26	\N	\N	1	2026-05-18 16:52:29.605905	f	16.26	2026-05-18 16:52:29.605905	\N	\N	1
348	124	19	11.37	18.96	14.38	\N	\N	1	2026-05-18 16:52:29.605905	f	14.74	2026-05-18 16:52:29.605905	\N	\N	1
349	124	20	10.16	15.82	16.11	\N	\N	1	2026-05-18 16:52:29.605905	f	15.03	2026-05-18 16:52:29.605905	\N	\N	1
350	124	21	17.77	11.58	17.72	\N	\N	1	2026-05-18 16:52:29.605905	f	16.84	2026-05-18 16:52:29.605905	\N	\N	1
351	124	22	13.22	16.55	9.71	\N	\N	1	2026-05-18 16:52:29.605905	f	11.92	2026-05-18 16:52:29.605905	\N	\N	1
352	124	23	14.00	15.00	14.84	\N	\N	1	2026-05-18 16:52:29.605905	f	14.90	2026-05-18 16:52:29.605905	\N	\N	1
353	124	24	15.83	13.83	13.37	\N	\N	1	2026-05-18 16:52:29.605905	f	14.20	2026-05-18 16:52:29.605905	\N	\N	1
354	124	25	16.05	15.74	11.23	\N	\N	1	2026-05-18 16:52:29.605905	f	13.27	2026-05-18 16:52:29.605905	\N	\N	1
355	124	26	16.69	16.97	12.53	\N	\N	1	2026-05-18 16:52:29.605905	f	14.37	2026-05-18 16:52:29.605905	\N	\N	1
356	124	27	12.22	15.70	11.91	\N	\N	1	2026-05-18 16:52:29.605905	f	12.90	2026-05-18 16:52:29.605905	\N	\N	1
357	125	17	11.76	14.82	14.28	\N	\N	1	2026-05-18 16:52:29.605905	f	14.09	2026-05-18 16:52:29.605905	\N	\N	1
358	125	18	13.77	13.35	15.94	\N	\N	1	2026-05-18 16:52:29.605905	f	15.25	2026-05-18 16:52:29.605905	\N	\N	1
359	125	19	15.84	17.02	14.40	\N	\N	1	2026-05-18 16:52:29.605905	f	15.33	2026-05-18 16:52:29.605905	\N	\N	1
360	125	20	14.64	14.09	9.87	\N	\N	1	2026-05-18 16:52:29.605905	f	11.90	2026-05-18 16:52:29.605905	\N	\N	1
361	125	21	11.57	16.02	16.23	\N	\N	1	2026-05-18 16:52:29.605905	f	15.42	2026-05-18 16:52:29.605905	\N	\N	1
362	125	22	13.77	18.59	9.79	\N	\N	1	2026-05-18 16:52:29.605905	f	12.40	2026-05-18 16:52:29.605905	\N	\N	1
363	125	23	13.45	15.33	14.93	\N	\N	1	2026-05-18 16:52:29.605905	f	14.90	2026-05-18 16:52:29.605905	\N	\N	1
364	125	24	12.88	14.19	13.65	\N	\N	1	2026-05-18 16:52:29.605905	f	13.84	2026-05-18 16:52:29.605905	\N	\N	1
365	125	25	12.31	11.40	13.93	\N	\N	1	2026-05-18 16:52:29.605905	f	13.44	2026-05-18 16:52:29.605905	\N	\N	1
366	125	26	16.81	12.00	12.52	\N	\N	1	2026-05-18 16:52:29.605905	f	13.59	2026-05-18 16:52:29.605905	\N	\N	1
367	125	27	15.10	15.03	16.18	\N	\N	1	2026-05-18 16:52:29.605905	f	15.93	2026-05-18 16:52:29.605905	\N	\N	1
368	126	17	16.34	14.13	9.74	\N	\N	1	2026-05-18 16:52:29.605905	f	12.17	2026-05-18 16:52:29.605905	\N	\N	1
369	126	18	13.01	15.87	16.79	\N	\N	1	2026-05-18 16:52:29.605905	f	16.02	2026-05-18 16:52:29.605905	\N	\N	1
370	126	19	17.64	16.80	14.51	\N	\N	1	2026-05-18 16:52:29.605905	f	15.72	2026-05-18 16:52:29.605905	\N	\N	1
371	126	20	12.50	12.65	13.37	\N	\N	1	2026-05-18 16:52:29.605905	f	13.35	2026-05-18 16:52:29.605905	\N	\N	1
372	126	21	16.02	13.11	9.35	\N	\N	1	2026-05-18 16:52:29.605905	f	11.71	2026-05-18 16:52:29.605905	\N	\N	1
373	126	22	11.77	13.49	16.48	\N	\N	1	2026-05-18 16:52:29.605905	f	15.20	2026-05-18 16:52:29.605905	\N	\N	1
374	126	23	12.46	13.22	16.90	\N	\N	1	2026-05-18 16:52:29.605905	f	15.55	2026-05-18 16:52:29.605905	\N	\N	1
375	126	24	17.79	14.53	9.77	\N	\N	1	2026-05-18 16:52:29.605905	f	12.54	2026-05-18 16:52:29.605905	\N	\N	1
376	126	25	13.02	18.05	14.37	\N	\N	1	2026-05-18 16:52:29.605905	f	14.91	2026-05-18 16:52:29.605905	\N	\N	1
377	126	26	12.89	17.11	16.90	\N	\N	1	2026-05-18 16:52:29.605905	f	16.26	2026-05-18 16:52:29.605905	\N	\N	1
378	126	27	13.40	17.08	9.70	\N	\N	1	2026-05-18 16:52:29.605905	f	12.03	2026-05-18 16:52:29.605905	\N	\N	1
379	127	17	14.02	17.83	12.32	\N	\N	1	2026-05-18 16:52:29.605905	f	13.85	2026-05-18 16:52:29.605905	\N	\N	1
380	127	18	16.37	11.29	14.12	\N	\N	1	2026-05-18 16:52:29.605905	f	14.35	2026-05-18 16:52:29.605905	\N	\N	1
381	127	19	11.90	18.06	12.69	\N	\N	1	2026-05-18 16:52:29.605905	f	13.68	2026-05-18 16:52:29.605905	\N	\N	1
382	127	20	13.16	18.60	15.25	\N	\N	1	2026-05-18 16:52:29.605905	f	15.56	2026-05-18 16:52:29.605905	\N	\N	1
383	127	21	17.70	12.37	16.99	\N	\N	1	2026-05-18 16:52:29.605905	f	16.51	2026-05-18 16:52:29.605905	\N	\N	1
384	127	22	11.94	16.49	13.40	\N	\N	1	2026-05-18 16:52:29.605905	f	13.87	2026-05-18 16:52:29.605905	\N	\N	1
385	127	23	11.50	11.15	10.58	\N	\N	1	2026-05-18 16:52:29.605905	f	11.23	2026-05-18 16:52:29.605905	\N	\N	1
386	127	24	15.86	15.20	12.83	\N	\N	1	2026-05-18 16:52:29.605905	f	14.10	2026-05-18 16:52:29.605905	\N	\N	1
387	127	25	12.49	17.90	16.36	\N	\N	1	2026-05-18 16:52:29.605905	f	15.98	2026-05-18 16:52:29.605905	\N	\N	1
388	127	26	15.98	16.27	12.36	\N	\N	1	2026-05-18 16:52:29.605905	f	14.02	2026-05-18 16:52:29.605905	\N	\N	1
389	127	27	16.45	17.87	9.43	\N	\N	1	2026-05-18 16:52:29.605905	f	12.61	2026-05-18 16:52:29.605905	\N	\N	1
390	128	17	12.10	14.49	14.61	\N	\N	1	2026-05-18 16:52:29.605905	f	14.30	2026-05-18 16:52:29.605905	\N	\N	1
391	128	18	10.79	13.53	14.53	\N	\N	1	2026-05-18 16:52:29.605905	f	13.84	2026-05-18 16:52:29.605905	\N	\N	1
392	128	19	17.58	16.22	16.28	\N	\N	1	2026-05-18 16:52:29.605905	f	16.68	2026-05-18 16:52:29.605905	\N	\N	1
393	128	20	11.37	18.96	14.94	\N	\N	1	2026-05-18 16:52:29.605905	f	15.07	2026-05-18 16:52:29.605905	\N	\N	1
394	128	21	15.54	12.48	11.77	\N	\N	1	2026-05-18 16:52:29.605905	f	12.97	2026-05-18 16:52:29.605905	\N	\N	1
395	128	22	14.84	12.30	9.19	\N	\N	1	2026-05-18 16:52:29.605905	f	11.25	2026-05-18 16:52:29.605905	\N	\N	1
396	128	23	10.98	13.62	17.64	\N	\N	1	2026-05-18 16:52:29.605905	f	15.76	2026-05-18 16:52:29.605905	\N	\N	1
397	128	24	13.93	16.78	9.08	\N	\N	1	2026-05-18 16:52:29.605905	f	11.72	2026-05-18 16:52:29.605905	\N	\N	1
398	128	25	10.81	18.75	13.17	\N	\N	1	2026-05-18 16:52:29.605905	f	13.86	2026-05-18 16:52:29.605905	\N	\N	1
399	128	26	17.80	16.42	15.02	\N	\N	1	2026-05-18 16:52:29.605905	f	16.00	2026-05-18 16:52:29.605905	\N	\N	1
400	128	27	10.39	11.65	11.55	\N	\N	1	2026-05-18 16:52:29.605905	f	11.67	2026-05-18 16:52:29.605905	\N	\N	1
401	129	17	15.34	13.00	10.02	\N	\N	1	2026-05-18 16:52:29.605905	f	11.96	2026-05-18 16:52:29.605905	\N	\N	1
402	129	18	10.19	14.81	13.51	\N	\N	1	2026-05-18 16:52:29.605905	f	13.31	2026-05-18 16:52:29.605905	\N	\N	1
403	129	19	14.08	13.55	15.76	\N	\N	1	2026-05-18 16:52:29.605905	f	15.24	2026-05-18 16:52:29.605905	\N	\N	1
404	129	20	10.72	14.88	17.49	\N	\N	1	2026-05-18 16:52:29.605905	f	15.82	2026-05-18 16:52:29.605905	\N	\N	1
405	129	21	17.37	18.49	13.02	\N	\N	1	2026-05-18 16:52:29.605905	f	15.04	2026-05-18 16:52:29.605905	\N	\N	1
406	129	22	10.14	18.76	11.17	\N	\N	1	2026-05-18 16:52:29.605905	f	12.53	2026-05-18 16:52:29.605905	\N	\N	1
407	129	23	15.96	17.36	14.43	\N	\N	1	2026-05-18 16:52:29.605905	f	15.43	2026-05-18 16:52:29.605905	\N	\N	1
408	129	24	14.00	18.99	13.42	\N	\N	1	2026-05-18 16:52:29.605905	f	14.69	2026-05-18 16:52:29.605905	\N	\N	1
409	129	25	11.25	18.91	14.09	\N	\N	1	2026-05-18 16:52:29.605905	f	14.53	2026-05-18 16:52:29.605905	\N	\N	1
410	129	26	12.91	13.30	10.21	\N	\N	1	2026-05-18 16:52:29.605905	f	11.64	2026-05-18 16:52:29.605905	\N	\N	1
411	129	27	12.01	17.11	10.58	\N	\N	1	2026-05-18 16:52:29.605905	f	12.29	2026-05-18 16:52:29.605905	\N	\N	1
412	130	17	12.90	17.15	9.45	\N	\N	1	2026-05-18 16:52:29.605905	f	11.79	2026-05-18 16:52:29.605905	\N	\N	1
413	130	18	16.81	12.06	14.68	\N	\N	1	2026-05-18 16:52:29.605905	f	14.90	2026-05-18 16:52:29.605905	\N	\N	1
414	130	19	14.85	13.71	17.35	\N	\N	1	2026-05-18 16:52:29.605905	f	16.37	2026-05-18 16:52:29.605905	\N	\N	1
415	130	20	13.40	18.65	13.26	\N	\N	1	2026-05-18 16:52:29.605905	f	14.42	2026-05-18 16:52:29.605905	\N	\N	1
416	130	21	11.46	16.59	11.77	\N	\N	1	2026-05-18 16:52:29.605905	f	12.81	2026-05-18 16:52:29.605905	\N	\N	1
417	130	22	17.36	16.73	10.38	\N	\N	1	2026-05-18 16:52:29.605905	f	13.18	2026-05-18 16:52:29.605905	\N	\N	1
418	130	23	12.52	18.62	11.19	\N	\N	1	2026-05-18 16:52:29.605905	f	13.00	2026-05-18 16:52:29.605905	\N	\N	1
419	130	24	11.82	18.57	11.89	\N	\N	1	2026-05-18 16:52:29.605905	f	13.27	2026-05-18 16:52:29.605905	\N	\N	1
420	130	25	11.29	11.94	15.26	\N	\N	1	2026-05-18 16:52:29.605905	f	14.12	2026-05-18 16:52:29.605905	\N	\N	1
421	130	26	15.82	12.84	15.45	\N	\N	1	2026-05-18 16:52:29.605905	f	15.29	2026-05-18 16:52:29.605905	\N	\N	1
422	130	27	16.58	12.59	16.47	\N	\N	1	2026-05-18 16:52:29.605905	f	16.01	2026-05-18 16:52:29.605905	\N	\N	1
423	131	17	12.44	18.07	10.55	\N	\N	1	2026-05-18 16:52:29.605905	f	12.51	2026-05-18 16:52:29.605905	\N	\N	1
424	131	18	17.54	12.58	17.04	\N	\N	1	2026-05-18 16:52:29.605905	f	16.54	2026-05-18 16:52:29.605905	\N	\N	1
425	131	19	16.17	11.85	13.95	\N	\N	1	2026-05-18 16:52:29.605905	f	14.30	2026-05-18 16:52:29.605905	\N	\N	1
426	131	20	13.51	11.24	12.12	\N	\N	1	2026-05-18 16:52:29.605905	f	12.57	2026-05-18 16:52:29.605905	\N	\N	1
427	131	21	17.62	16.93	12.79	\N	\N	1	2026-05-18 16:52:29.605905	f	14.71	2026-05-18 16:52:29.605905	\N	\N	1
428	131	22	17.02	11.60	17.69	\N	\N	1	2026-05-18 16:52:29.605905	f	16.67	2026-05-18 16:52:29.605905	\N	\N	1
429	131	23	12.87	15.77	17.44	\N	\N	1	2026-05-18 16:52:29.605905	f	16.36	2026-05-18 16:52:29.605905	\N	\N	1
430	131	24	13.65	18.73	13.02	\N	\N	1	2026-05-18 16:52:29.605905	f	14.34	2026-05-18 16:52:29.605905	\N	\N	1
431	131	25	10.48	11.24	12.36	\N	\N	1	2026-05-18 16:52:29.605905	f	12.11	2026-05-18 16:52:29.605905	\N	\N	1
432	131	26	10.03	18.37	11.82	\N	\N	1	2026-05-18 16:52:29.605905	f	12.84	2026-05-18 16:52:29.605905	\N	\N	1
433	131	27	13.83	11.94	17.03	\N	\N	1	2026-05-18 16:52:29.605905	f	15.69	2026-05-18 16:52:29.605905	\N	\N	1
434	116	28	10.66	11.72	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.81	2026-05-18 16:52:29.605905	\N	\N	2
435	116	29	10.85	18.02	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.85	2026-05-18 16:52:29.605905	\N	\N	2
436	116	30	11.96	11.22	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.99	2026-05-18 16:52:29.605905	\N	\N	2
437	116	31	10.90	13.34	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.11	2026-05-18 16:52:29.605905	\N	\N	2
438	116	32	11.34	14.27	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.35	2026-05-18 16:52:29.605905	\N	\N	2
439	116	33	15.30	16.27	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.46	2026-05-18 16:52:29.605905	\N	\N	2
440	116	34	13.87	13.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.72	2026-05-18 16:52:29.605905	\N	\N	2
441	116	35	16.39	16.33	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.69	2026-05-18 16:52:29.605905	\N	\N	2
442	117	28	11.38	17.50	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.88	2026-05-18 16:52:29.605905	\N	\N	2
443	117	29	17.58	14.21	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.59	2026-05-18 16:52:29.605905	\N	\N	2
444	117	30	11.36	18.24	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.99	2026-05-18 16:52:29.605905	\N	\N	2
445	117	31	17.93	13.59	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.56	2026-05-18 16:52:29.605905	\N	\N	2
446	117	32	17.46	18.72	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.29	2026-05-18 16:52:29.605905	\N	\N	2
447	117	33	16.32	14.57	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.40	2026-05-18 16:52:29.605905	\N	\N	2
448	117	34	13.26	15.76	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.97	2026-05-18 16:52:29.605905	\N	\N	2
449	117	35	15.13	17.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.65	2026-05-18 16:52:29.605905	\N	\N	2
450	118	28	15.92	15.73	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.50	2026-05-18 16:52:29.605905	\N	\N	2
451	118	29	11.84	15.50	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.65	2026-05-18 16:52:29.605905	\N	\N	2
452	118	30	14.68	14.62	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.08	2026-05-18 16:52:29.605905	\N	\N	2
453	118	31	14.93	18.09	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.68	2026-05-18 16:52:29.605905	\N	\N	2
454	118	32	15.18	17.90	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.70	2026-05-18 16:52:29.605905	\N	\N	2
455	118	33	12.56	16.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.99	2026-05-18 16:52:29.605905	\N	\N	2
456	118	34	11.21	16.60	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.70	2026-05-18 16:52:29.605905	\N	\N	2
457	118	35	15.19	15.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.36	2026-05-18 16:52:29.605905	\N	\N	2
458	119	28	12.34	11.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.15	2026-05-18 16:52:29.605905	\N	\N	2
459	119	29	10.31	18.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.84	2026-05-18 16:52:29.605905	\N	\N	2
460	119	30	12.28	11.65	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.12	2026-05-18 16:52:29.605905	\N	\N	2
461	119	31	13.93	11.17	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.37	2026-05-18 16:52:29.605905	\N	\N	2
462	119	32	10.27	16.08	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.43	2026-05-18 16:52:29.605905	\N	\N	2
463	119	33	10.84	15.09	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.38	2026-05-18 16:52:29.605905	\N	\N	2
464	119	34	10.53	13.94	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.14	2026-05-18 16:52:29.605905	\N	\N	2
465	119	35	13.10	11.22	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.22	2026-05-18 16:52:29.605905	\N	\N	2
466	120	28	13.99	14.52	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.92	2026-05-18 16:52:29.605905	\N	\N	2
467	120	29	14.05	16.98	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.33	2026-05-18 16:52:29.605905	\N	\N	2
468	120	30	12.19	14.18	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.51	2026-05-18 16:52:29.605905	\N	\N	2
469	120	31	12.11	11.67	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.09	2026-05-18 16:52:29.605905	\N	\N	2
470	120	32	16.44	13.84	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.30	2026-05-18 16:52:29.605905	\N	\N	2
471	120	33	17.44	14.48	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.60	2026-05-18 16:52:29.605905	\N	\N	2
472	120	34	10.85	15.31	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.42	2026-05-18 16:52:29.605905	\N	\N	2
473	120	35	10.22	12.87	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.90	2026-05-18 16:52:29.605905	\N	\N	2
474	121	28	10.57	14.99	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.31	2026-05-18 16:52:29.605905	\N	\N	2
475	121	29	13.80	15.71	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.07	2026-05-18 16:52:29.605905	\N	\N	2
476	121	30	12.31	12.70	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.29	2026-05-18 16:52:29.605905	\N	\N	2
477	121	31	15.94	17.46	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.78	2026-05-18 16:52:29.605905	\N	\N	2
478	121	32	14.65	13.24	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.85	2026-05-18 16:52:29.605905	\N	\N	2
479	121	33	17.44	18.87	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	7.31	2026-05-18 16:52:29.605905	\N	\N	2
480	121	34	16.91	17.10	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.92	2026-05-18 16:52:29.605905	\N	\N	2
481	121	35	12.45	11.23	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.09	2026-05-18 16:52:29.605905	\N	\N	2
482	122	28	13.24	15.62	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.95	2026-05-18 16:52:29.605905	\N	\N	2
483	122	29	14.12	12.31	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.59	2026-05-18 16:52:29.605905	\N	\N	2
484	122	30	12.27	15.70	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.77	2026-05-18 16:52:29.605905	\N	\N	2
485	122	31	17.75	12.55	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.36	2026-05-18 16:52:29.605905	\N	\N	2
486	122	32	13.24	11.52	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.29	2026-05-18 16:52:29.605905	\N	\N	2
487	122	33	12.45	18.21	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.20	2026-05-18 16:52:29.605905	\N	\N	2
488	122	34	11.10	15.14	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.44	2026-05-18 16:52:29.605905	\N	\N	2
489	122	35	12.24	18.58	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.22	2026-05-18 16:52:29.605905	\N	\N	2
490	123	28	15.14	14.09	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.08	2026-05-18 16:52:29.605905	\N	\N	2
491	123	29	12.56	17.10	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.05	2026-05-18 16:52:29.605905	\N	\N	2
492	123	30	10.41	16.88	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.58	2026-05-18 16:52:29.605905	\N	\N	2
493	123	31	12.63	11.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.21	2026-05-18 16:52:29.605905	\N	\N	2
494	123	32	13.15	15.29	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.88	2026-05-18 16:52:29.605905	\N	\N	2
495	123	33	12.18	11.75	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.12	2026-05-18 16:52:29.605905	\N	\N	2
496	123	34	11.38	17.68	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.90	2026-05-18 16:52:29.605905	\N	\N	2
497	123	35	11.68	16.91	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.84	2026-05-18 16:52:29.605905	\N	\N	2
498	124	28	11.21	12.07	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.97	2026-05-18 16:52:29.605905	\N	\N	2
499	124	29	11.63	17.77	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.97	2026-05-18 16:52:29.605905	\N	\N	2
500	124	30	11.41	16.37	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.70	2026-05-18 16:52:29.605905	\N	\N	2
501	124	31	10.21	11.00	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.60	2026-05-18 16:52:29.605905	\N	\N	2
502	124	32	14.05	12.72	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.65	2026-05-18 16:52:29.605905	\N	\N	2
503	124	33	17.04	14.47	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.52	2026-05-18 16:52:29.605905	\N	\N	2
504	124	34	11.15	11.81	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.92	2026-05-18 16:52:29.605905	\N	\N	2
505	124	35	11.60	18.98	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.16	2026-05-18 16:52:29.605905	\N	\N	2
506	125	28	16.14	12.12	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.97	2026-05-18 16:52:29.605905	\N	\N	2
507	125	29	13.46	11.66	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.36	2026-05-18 16:52:29.605905	\N	\N	2
508	125	30	15.41	14.44	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.19	2026-05-18 16:52:29.605905	\N	\N	2
509	125	31	15.79	17.30	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.73	2026-05-18 16:52:29.605905	\N	\N	2
510	125	32	11.99	17.13	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.94	2026-05-18 16:52:29.605905	\N	\N	2
511	125	33	14.08	16.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.24	2026-05-18 16:52:29.605905	\N	\N	2
512	125	34	14.84	16.00	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.33	2026-05-18 16:52:29.605905	\N	\N	2
513	125	35	14.96	13.26	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.91	2026-05-18 16:52:29.605905	\N	\N	2
514	126	28	11.90	13.18	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.29	2026-05-18 16:52:29.605905	\N	\N	2
515	126	29	13.84	16.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.13	2026-05-18 16:52:29.605905	\N	\N	2
516	126	30	12.40	14.58	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.61	2026-05-18 16:52:29.605905	\N	\N	2
517	126	31	16.59	15.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.59	2026-05-18 16:52:29.605905	\N	\N	2
518	126	32	12.97	18.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.34	2026-05-18 16:52:29.605905	\N	\N	2
519	126	33	13.63	11.30	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.33	2026-05-18 16:52:29.605905	\N	\N	2
520	126	34	15.58	14.66	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.26	2026-05-18 16:52:29.605905	\N	\N	2
521	126	35	16.77	14.00	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.39	2026-05-18 16:52:29.605905	\N	\N	2
522	127	28	15.93	13.42	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.13	2026-05-18 16:52:29.605905	\N	\N	2
523	127	29	14.00	18.71	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.59	2026-05-18 16:52:29.605905	\N	\N	2
524	127	30	13.21	14.95	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.83	2026-05-18 16:52:29.605905	\N	\N	2
525	127	31	16.04	12.67	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.04	2026-05-18 16:52:29.605905	\N	\N	2
526	127	32	11.44	17.19	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.84	2026-05-18 16:52:29.605905	\N	\N	2
527	127	33	15.99	16.11	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.58	2026-05-18 16:52:29.605905	\N	\N	2
528	127	34	15.55	11.76	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.79	2026-05-18 16:52:29.605905	\N	\N	2
529	127	35	13.57	15.08	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.93	2026-05-18 16:52:29.605905	\N	\N	2
530	128	28	11.60	16.20	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.71	2026-05-18 16:52:29.605905	\N	\N	2
531	128	29	11.78	18.33	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.09	2026-05-18 16:52:29.605905	\N	\N	2
532	128	30	13.20	11.94	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.35	2026-05-18 16:52:29.605905	\N	\N	2
533	128	31	14.73	13.80	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.95	2026-05-18 16:52:29.605905	\N	\N	2
534	128	32	11.52	18.24	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.02	2026-05-18 16:52:29.605905	\N	\N	2
535	128	33	13.36	12.45	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.46	2026-05-18 16:52:29.605905	\N	\N	2
536	128	34	16.43	15.98	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.64	2026-05-18 16:52:29.605905	\N	\N	2
537	128	35	12.86	11.47	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.21	2026-05-18 16:52:29.605905	\N	\N	2
538	129	28	15.20	17.64	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.66	2026-05-18 16:52:29.605905	\N	\N	2
539	129	29	15.21	17.31	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.61	2026-05-18 16:52:29.605905	\N	\N	2
540	129	30	13.52	13.19	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.61	2026-05-18 16:52:29.605905	\N	\N	2
541	129	31	12.01	14.83	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.57	2026-05-18 16:52:29.605905	\N	\N	2
542	129	32	11.82	11.52	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.01	2026-05-18 16:52:29.605905	\N	\N	2
543	129	33	16.04	12.51	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.01	2026-05-18 16:52:29.605905	\N	\N	2
544	129	34	14.51	13.57	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.87	2026-05-18 16:52:29.605905	\N	\N	2
545	129	35	13.64	16.08	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.10	2026-05-18 16:52:29.605905	\N	\N	2
546	130	28	14.36	15.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.07	2026-05-18 16:52:29.605905	\N	\N	2
547	130	29	17.25	13.70	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.44	2026-05-18 16:52:29.605905	\N	\N	2
548	130	30	11.82	12.36	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.14	2026-05-18 16:52:29.605905	\N	\N	2
549	130	31	11.01	17.43	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.79	2026-05-18 16:52:29.605905	\N	\N	2
550	130	32	11.24	11.00	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	4.81	2026-05-18 16:52:29.605905	\N	\N	2
551	130	33	15.83	16.97	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.68	2026-05-18 16:52:29.605905	\N	\N	2
552	130	34	15.86	18.35	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.91	2026-05-18 16:52:29.605905	\N	\N	2
553	130	35	11.96	11.78	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.08	2026-05-18 16:52:29.605905	\N	\N	2
554	131	28	13.36	17.71	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.31	2026-05-18 16:52:29.605905	\N	\N	2
555	131	29	12.15	13.28	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.35	2026-05-18 16:52:29.605905	\N	\N	2
556	131	30	17.81	14.85	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.74	2026-05-18 16:52:29.605905	\N	\N	2
557	131	31	14.61	15.17	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.15	2026-05-18 16:52:29.605905	\N	\N	2
558	131	32	11.77	18.09	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.05	2026-05-18 16:52:29.605905	\N	\N	2
559	131	33	11.77	16.52	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.80	2026-05-18 16:52:29.605905	\N	\N	2
560	131	34	17.79	12.02	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	6.28	2026-05-18 16:52:29.605905	\N	\N	2
561	131	35	11.28	16.01	0.00	\N	\N	1	2026-05-18 16:52:29.605905	f	5.62	2026-05-18 16:52:29.605905	\N	\N	2
\.


--
-- Data for Name: message_attachments; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.message_attachments (attachment_id, message_id, file_url, file_type, file_name, file_size, created_at) FROM stdin;
\.


--
-- Data for Name: message_reads; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.message_reads (message_id, user_id, read_at) FROM stdin;
\.


--
-- Data for Name: messages; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.messages (message_id, channel_id, sender_id, content, sent_at, updated_at, is_deleted, deleted_at, deleted_by, edited_at, attachment_url, attachment_name) FROM stdin;
2	1	20	Hi everyone — TP1 specifications are now on the resources page. See you in lab tomorrow!	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	f	\N	\N	\N	\N	\N
3	1	100	Thank you sir, will check it tonight.	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	f	\N	\N	\N	\N	\N
4	2	20	OOP project teams must be registered by Friday — list yourselves in the shared sheet.	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	f	\N	\N	\N	\N	\N
5	2	116	Our team is ready: Billal, Kenza, Riad, Dounia.	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	f	\N	\N	\N	\N	\N
6	3	10	Reminder: grade submission deadline is May 31. Please double-check before final import.	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905	f	\N	\N	\N	\N	\N
\.


--
-- Data for Name: module_prerequisites; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.module_prerequisites (module_id, prereq_id, updated_at) FROM stdin;
\.


--
-- Data for Name: module_teachers; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.module_teachers (id, module_id, teacher_id, session_type, created_at) FROM stdin;
2	1	21	CM	2026-05-18 16:52:29.605905
3	1	21	TD	2026-05-18 16:52:29.605905
4	2	20	CM	2026-05-18 16:52:29.605905
5	2	20	TD	2026-05-18 16:52:29.605905
6	2	20	TP	2026-05-18 16:52:29.605905
7	3	22	CM	2026-05-18 16:52:29.605905
8	3	22	TD	2026-05-18 16:52:29.605905
9	4	22	CM	2026-05-18 16:52:29.605905
10	4	22	TD	2026-05-18 16:52:29.605905
11	5	22	CM	2026-05-18 16:52:29.605905
12	5	22	TP	2026-05-18 16:52:29.605905
13	6	21	CM	2026-05-18 16:52:29.605905
14	6	21	TD	2026-05-18 16:52:29.605905
15	7	22	CM	2026-05-18 16:52:29.605905
16	7	22	TD	2026-05-18 16:52:29.605905
17	8	23	CM	2026-05-18 16:52:29.605905
18	9	21	CM	2026-05-18 16:52:29.605905
19	9	21	TD	2026-05-18 16:52:29.605905
20	10	20	CM	2026-05-18 16:52:29.605905
21	10	20	TD	2026-05-18 16:52:29.605905
22	10	20	TP	2026-05-18 16:52:29.605905
23	11	22	CM	2026-05-18 16:52:29.605905
24	11	22	TP	2026-05-18 16:52:29.605905
25	12	23	CM	2026-05-18 16:52:29.605905
26	13	21	CM	2026-05-18 16:52:29.605905
27	13	21	TD	2026-05-18 16:52:29.605905
28	14	22	CM	2026-05-18 16:52:29.605905
29	14	22	TP	2026-05-18 16:52:29.605905
30	15	21	CM	2026-05-18 16:52:29.605905
31	15	21	TD	2026-05-18 16:52:29.605905
32	16	22	CM	2026-05-18 16:52:29.605905
33	16	22	TD	2026-05-18 16:52:29.605905
34	17	21	CM	2026-05-18 16:52:29.605905
35	17	21	TD	2026-05-18 16:52:29.605905
36	18	21	CM	2026-05-18 16:52:29.605905
37	18	21	TD	2026-05-18 16:52:29.605905
38	19	23	CM	2026-05-18 16:52:29.605905
39	20	23	CM	2026-05-18 16:52:29.605905
40	21	22	CM	2026-05-18 16:52:29.605905
41	21	22	TD	2026-05-18 16:52:29.605905
42	22	22	CM	2026-05-18 16:52:29.605905
43	22	22	TP	2026-05-18 16:52:29.605905
44	23	23	CM	2026-05-18 16:52:29.605905
45	24	23	CM	2026-05-18 16:52:29.605905
46	25	20	CM	2026-05-18 16:52:29.605905
47	25	20	TD	2026-05-18 16:52:29.605905
48	25	20	TP	2026-05-18 16:52:29.605905
49	26	20	CM	2026-05-18 16:52:29.605905
50	27	21	CM	2026-05-18 16:52:29.605905
51	27	21	TD	2026-05-18 16:52:29.605905
52	28	23	CM	2026-05-18 16:52:29.605905
53	29	23	CM	2026-05-18 16:52:29.605905
54	30	20	CM	2026-05-18 16:52:29.605905
55	30	20	TD	2026-05-18 16:52:29.605905
56	31	21	CM	2026-05-18 16:52:29.605905
57	31	21	TD	2026-05-18 16:52:29.605905
58	32	21	CM	2026-05-18 16:52:29.605905
59	32	21	TD	2026-05-18 16:52:29.605905
60	33	20	CM	2026-05-18 16:52:29.605905
61	33	20	TD	2026-05-18 16:52:29.605905
62	33	20	TP	2026-05-18 16:52:29.605905
63	34	22	CM	2026-05-18 16:52:29.605905
64	34	22	TD	2026-05-18 16:52:29.605905
65	35	21	CM	2026-05-18 16:52:29.605905
66	35	21	TD	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: modules; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.modules (module_id, name, updated_at, coefficient, ects_credits, is_deleted, deleted_at, created_at, code, description) FROM stdin;
1	Algebra 1	2026-05-18 16:52:29.605905	3	6	f	\N	2026-05-18 16:52:29.605905	MATH101	Linear algebra fundamentals: vector spaces, matrices, determinants.
2	Algorithms and Static Data Structures	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	CS101	Algorithmic thinking, arrays, structs, complexity analysis.
3	Architecture of Computer 1	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	CS102	Combinational logic, number representations, basic CPU architecture.
4	Electricity	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	PHYS101	Electrostatics, DC circuits, Kirchhoff's laws.
5	Introduction to the Operating System 1	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	CS103	OS concepts, processes, files, shell basics.
6	Mathematical Analysis 1	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	MATH102	Limits, continuity, differentiation, integration of functions of one variable.
7	Network Foundation	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	CS104	OSI/TCP-IP models, addressing, basic protocols.
8	Written Expression Technique (Eng)	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	LANG101	Academic writing skills in English.
9	Algebra 2	2026-05-18 16:52:29.605905	3	6	f	\N	2026-05-18 16:52:29.605905	MATH201	Diagonalization, bilinear forms, advanced linear algebra.
10	Algorithms and Dynamic Data Structures	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	CS201	Linked lists, trees, graphs, dynamic programming.
11	Electronic 1	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	EE201	Semiconductors, diodes, BJT and MOSFET amplifiers.
12	English	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	LANG201	Communicative English: speaking, listening, presentations.
13	Graph Theory	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH202	Graphs, trees, traversal, shortest path, matching.
14	Introduction to the Operating System 2	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	CS202	Memory management, scheduling, synchronization, file systems.
15	Mathematical Analysis 2	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	MATH203	Sequences, series, multivariable calculus.
16	Network Foundation 2	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	CS203	Routing, switching, ARP/ICMP/DHCP, network simulation.
17	Algebra 3	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH301	Algebraic structures: groups, rings, fields.
18	Analysis 3	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH302	Numerical series, integrals depending on a parameter, Fourier series.
19	Business Economics	2026-05-18 16:52:29.605905	2	3	f	\N	2026-05-18 16:52:29.605905	ECON301	Micro/macroeconomic principles for engineers.
20	Citizenship	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	HUM301	Civic education, ethics, institutions of Algeria.
21	Computer Architecture 2	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	CS301	Pipelining, cache, memory hierarchy, assembly programming.
22	Electronic 2	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	EE301	Operational amplifiers, signal conditioning, sequential logic.
23	English (S3)	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	LANG301	Technical English for computer science.
24	History of Algeria	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	HIST301	Pre-colonial, colonial and post-independence history.
25	Introduction to Data Bases	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	CS302	Relational model, SQL, normalization, transactions.
26	Multidisciplinary Project	2026-05-18 16:52:29.605905	2	3	f	\N	2026-05-18 16:52:29.605905	PROJ301	Cross-disciplinary team project, registration & defense.
27	Probability and Statistics	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH303	Probability spaces, random variables, descriptive & inferential stats.
28	Citizenship 4	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	HUM401	Civic engagement, sustainable development, ethics.
29	History of Algeria 4	2026-05-18 16:52:29.605905	1	2	f	\N	2026-05-18 16:52:29.605905	HIST401	Modern Algerian history and political institutions.
30	Introduction to Systems Information	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	CS401	Information-systems methodology, MERISE, UML, modeling.
31	Mathematical Analysis 4	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH401	Complex analysis, residues, conformal mappings.
32	Mathematical Logic	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH402	Propositional & first-order logic, proofs, formal systems.
33	Object Oriented Programming	2026-05-18 16:52:29.605905	4	6	f	\N	2026-05-18 16:52:29.605905	CS402	OOP with Java: classes, inheritance, polymorphism, design patterns.
34	Optics and Electromagnetic Waves	2026-05-18 16:52:29.605905	2	4	f	\N	2026-05-18 16:52:29.605905	PHYS401	Wave optics, Maxwell's equations, EM propagation.
35	Probability and Statistics 2	2026-05-18 16:52:29.605905	3	5	f	\N	2026-05-18 16:52:29.605905	MATH403	Estimation, hypothesis testing, regression.
\.


--
-- Data for Name: notifications; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.notifications (notification_id, user_id, type, title, body, is_read, reference_table, reference_id, created_at, link) FROM stdin;
2	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 16.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
3	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 14.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
4	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 12.21	f	\N	\N	2026-05-18 16:52:29.605905	\N
5	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 13.49	f	\N	\N	2026-05-18 16:52:29.605905	\N
6	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 13.39	f	\N	\N	2026-05-18 16:52:29.605905	\N
7	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 14.66	f	\N	\N	2026-05-18 16:52:29.605905	\N
8	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 15.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
9	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 14.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
10	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 14.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
11	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 13.96	f	\N	\N	2026-05-18 16:52:29.605905	\N
12	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 17.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
13	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 13.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
14	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
15	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 12.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
16	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 15.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
17	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 16.45	f	\N	\N	2026-05-18 16:52:29.605905	\N
18	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 14.62	f	\N	\N	2026-05-18 16:52:29.605905	\N
19	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.63	f	\N	\N	2026-05-18 16:52:29.605905	\N
20	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 13.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
21	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 15.44	f	\N	\N	2026-05-18 16:52:29.605905	\N
22	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 12.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
23	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 12.78	f	\N	\N	2026-05-18 16:52:29.605905	\N
24	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 15.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
25	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
26	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 14.86	f	\N	\N	2026-05-18 16:52:29.605905	\N
27	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 14.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
28	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 12.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
29	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 14.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
30	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 14.28	f	\N	\N	2026-05-18 16:52:29.605905	\N
31	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 12.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
32	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 12.28	f	\N	\N	2026-05-18 16:52:29.605905	\N
33	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 13.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
34	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 15.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
35	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 14.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
36	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 14.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
37	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 16.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
38	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 16.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
39	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 17.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
40	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
41	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 12.62	f	\N	\N	2026-05-18 16:52:29.605905	\N
42	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 15.63	f	\N	\N	2026-05-18 16:52:29.605905	\N
43	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 11.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
44	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 13.65	f	\N	\N	2026-05-18 16:52:29.605905	\N
45	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 13.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
46	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 13.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
47	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 11.91	f	\N	\N	2026-05-18 16:52:29.605905	\N
48	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 13.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
49	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 14.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
50	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 14.75	f	\N	\N	2026-05-18 16:52:29.605905	\N
51	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.21	f	\N	\N	2026-05-18 16:52:29.605905	\N
52	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 12.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
53	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 11.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
54	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.05	f	\N	\N	2026-05-18 16:52:29.605905	\N
55	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 15.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
56	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 16.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
57	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 14.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
58	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 13.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
59	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
60	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 15.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
61	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 14.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
62	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 13.77	f	\N	\N	2026-05-18 16:52:29.605905	\N
63	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 14.86	f	\N	\N	2026-05-18 16:52:29.605905	\N
64	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.64	f	\N	\N	2026-05-18 16:52:29.605905	\N
65	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 13.62	f	\N	\N	2026-05-18 16:52:29.605905	\N
66	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 13.89	f	\N	\N	2026-05-18 16:52:29.605905	\N
67	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 14.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
68	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 14.45	f	\N	\N	2026-05-18 16:52:29.605905	\N
69	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 15.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
70	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 16.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
71	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 12.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
72	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 12.18	f	\N	\N	2026-05-18 16:52:29.605905	\N
73	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 14.08	f	\N	\N	2026-05-18 16:52:29.605905	\N
74	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 15.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
75	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
76	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 14.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
77	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 11.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
78	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 16.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
79	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 15.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
80	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
81	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 12.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
82	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 16.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
83	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
84	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 13.63	f	\N	\N	2026-05-18 16:52:29.605905	\N
85	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 15.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
86	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
87	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 14.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
88	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
89	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.83	f	\N	\N	2026-05-18 16:52:29.605905	\N
90	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 13.43	f	\N	\N	2026-05-18 16:52:29.605905	\N
91	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 16.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
92	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 15.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
93	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 12.77	f	\N	\N	2026-05-18 16:52:29.605905	\N
94	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.07	f	\N	\N	2026-05-18 16:52:29.605905	\N
95	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 15.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
96	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 12.67	f	\N	\N	2026-05-18 16:52:29.605905	\N
97	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 16.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
98	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 13.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
99	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.38	f	\N	\N	2026-05-18 16:52:29.605905	\N
100	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 13.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
101	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 14.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
102	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.27	f	\N	\N	2026-05-18 16:52:29.605905	\N
103	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 15.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
104	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.47	f	\N	\N	2026-05-18 16:52:29.605905	\N
105	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
106	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 15.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
107	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 14.48	f	\N	\N	2026-05-18 16:52:29.605905	\N
108	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 11.94	f	\N	\N	2026-05-18 16:52:29.605905	\N
109	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 15.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
110	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 15.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
111	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 14.60	f	\N	\N	2026-05-18 16:52:29.605905	\N
112	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 16.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
113	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.25	f	\N	\N	2026-05-18 16:52:29.605905	\N
114	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 15.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
115	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 16.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
116	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 16.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
117	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 14.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
118	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 16.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
119	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 12.91	f	\N	\N	2026-05-18 16:52:29.605905	\N
120	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 14.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
121	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
122	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 1 est : 17.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
123	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 2 est : 15.67	f	\N	\N	2026-05-18 16:52:29.605905	\N
124	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 3 est : 14.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
125	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 4 est : 12.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
126	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 5 est : 16.62	f	\N	\N	2026-05-18 16:52:29.605905	\N
127	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 6 est : 15.45	f	\N	\N	2026-05-18 16:52:29.605905	\N
128	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 7 est : 15.10	f	\N	\N	2026-05-18 16:52:29.605905	\N
129	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 8 est : 15.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
130	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
131	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
132	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 5.74	f	\N	\N	2026-05-18 16:52:29.605905	\N
133	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
134	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.21	f	\N	\N	2026-05-18 16:52:29.605905	\N
135	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
136	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 4.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
137	100	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 7.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
138	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
139	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
140	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
141	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
142	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 5.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
143	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
144	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 4.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
145	101	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
146	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
147	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
148	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 4.95	f	\N	\N	2026-05-18 16:52:29.605905	\N
149	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.80	f	\N	\N	2026-05-18 16:52:29.605905	\N
150	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.43	f	\N	\N	2026-05-18 16:52:29.605905	\N
151	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 4.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
152	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
153	102	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.74	f	\N	\N	2026-05-18 16:52:29.605905	\N
154	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 4.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
155	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 4.78	f	\N	\N	2026-05-18 16:52:29.605905	\N
156	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
157	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.52	f	\N	\N	2026-05-18 16:52:29.605905	\N
158	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 5.94	f	\N	\N	2026-05-18 16:52:29.605905	\N
159	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
160	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
161	103	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.77	f	\N	\N	2026-05-18 16:52:29.605905	\N
162	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.24	f	\N	\N	2026-05-18 16:52:29.605905	\N
163	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 4.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
164	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
165	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.41	f	\N	\N	2026-05-18 16:52:29.605905	\N
166	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 4.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
167	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 7.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
168	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
169	104	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 4.95	f	\N	\N	2026-05-18 16:52:29.605905	\N
170	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
171	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
172	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
173	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 7.32	f	\N	\N	2026-05-18 16:52:29.605905	\N
174	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
175	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
176	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
177	105	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
178	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.23	f	\N	\N	2026-05-18 16:52:29.605905	\N
179	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
180	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
181	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.60	f	\N	\N	2026-05-18 16:52:29.605905	\N
182	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
183	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
184	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
185	106	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 4.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
186	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
187	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 4.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
188	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
189	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
190	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
191	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
192	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.80	f	\N	\N	2026-05-18 16:52:29.605905	\N
193	107	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
194	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.96	f	\N	\N	2026-05-18 16:52:29.605905	\N
195	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
196	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.05	f	\N	\N	2026-05-18 16:52:29.605905	\N
197	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 6.39	f	\N	\N	2026-05-18 16:52:29.605905	\N
198	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 5.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
199	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
200	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 5.75	f	\N	\N	2026-05-18 16:52:29.605905	\N
201	108	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.27	f	\N	\N	2026-05-18 16:52:29.605905	\N
202	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
203	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
204	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 5.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
205	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 6.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
206	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 7.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
207	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.32	f	\N	\N	2026-05-18 16:52:29.605905	\N
208	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 7.05	f	\N	\N	2026-05-18 16:52:29.605905	\N
209	109	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.74	f	\N	\N	2026-05-18 16:52:29.605905	\N
210	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
211	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.64	f	\N	\N	2026-05-18 16:52:29.605905	\N
212	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
213	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 6.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
214	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
215	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
216	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 5.66	f	\N	\N	2026-05-18 16:52:29.605905	\N
217	110	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.78	f	\N	\N	2026-05-18 16:52:29.605905	\N
218	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
219	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
220	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 5.55	f	\N	\N	2026-05-18 16:52:29.605905	\N
221	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 7.24	f	\N	\N	2026-05-18 16:52:29.605905	\N
222	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.63	f	\N	\N	2026-05-18 16:52:29.605905	\N
223	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.98	f	\N	\N	2026-05-18 16:52:29.605905	\N
224	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
225	111	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
226	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 6.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
227	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 6.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
228	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.18	f	\N	\N	2026-05-18 16:52:29.605905	\N
229	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 4.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
230	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
231	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
232	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
233	112	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 5.66	f	\N	\N	2026-05-18 16:52:29.605905	\N
234	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 7.19	f	\N	\N	2026-05-18 16:52:29.605905	\N
235	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
236	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.44	f	\N	\N	2026-05-18 16:52:29.605905	\N
237	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 6.06	f	\N	\N	2026-05-18 16:52:29.605905	\N
238	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 6.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
239	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 5.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
240	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
241	113	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.52	f	\N	\N	2026-05-18 16:52:29.605905	\N
242	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 5.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
243	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
244	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 5.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
245	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
246	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 5.41	f	\N	\N	2026-05-18 16:52:29.605905	\N
247	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
248	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 6.95	f	\N	\N	2026-05-18 16:52:29.605905	\N
249	114	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
250	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 9 est : 7.28	f	\N	\N	2026-05-18 16:52:29.605905	\N
251	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 10 est : 5.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
252	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 11 est : 6.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
253	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 12 est : 5.60	f	\N	\N	2026-05-18 16:52:29.605905	\N
254	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 13 est : 5.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
255	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 14 est : 6.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
256	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 15 est : 5.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
257	115	GRADE_POSTED	Note Publiée	Votre note finale pour le module 16 est : 6.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
258	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 17.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
259	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 15.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
260	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 16.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
261	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 13.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
262	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 12.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
263	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 14.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
264	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 15.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
265	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 13.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
266	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 15.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
267	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 14.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
268	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
269	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 15.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
270	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 11.24	f	\N	\N	2026-05-18 16:52:29.605905	\N
271	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 16.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
272	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.67	f	\N	\N	2026-05-18 16:52:29.605905	\N
273	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 16.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
274	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 15.40	f	\N	\N	2026-05-18 16:52:29.605905	\N
275	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 11.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
276	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 17.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
277	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 16.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
278	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 12.40	f	\N	\N	2026-05-18 16:52:29.605905	\N
279	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 16.06	f	\N	\N	2026-05-18 16:52:29.605905	\N
280	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 16.48	f	\N	\N	2026-05-18 16:52:29.605905	\N
281	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 13.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
282	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 14.65	f	\N	\N	2026-05-18 16:52:29.605905	\N
283	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 13.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
284	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.86	f	\N	\N	2026-05-18 16:52:29.605905	\N
285	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 14.47	f	\N	\N	2026-05-18 16:52:29.605905	\N
286	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 16.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
287	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 12.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
288	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 15.43	f	\N	\N	2026-05-18 16:52:29.605905	\N
289	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 13.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
290	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 16.78	f	\N	\N	2026-05-18 16:52:29.605905	\N
291	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 16.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
292	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 13.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
293	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
294	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.48	f	\N	\N	2026-05-18 16:52:29.605905	\N
295	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
296	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 14.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
297	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 12.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
298	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 16.80	f	\N	\N	2026-05-18 16:52:29.605905	\N
299	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 11.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
300	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 15.96	f	\N	\N	2026-05-18 16:52:29.605905	\N
301	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 11.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
302	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 12.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
303	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 15.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
304	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 12.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
305	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.94	f	\N	\N	2026-05-18 16:52:29.605905	\N
306	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
307	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 13.40	f	\N	\N	2026-05-18 16:52:29.605905	\N
308	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 13.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
309	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 11.94	f	\N	\N	2026-05-18 16:52:29.605905	\N
310	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 12.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
311	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 16.10	f	\N	\N	2026-05-18 16:52:29.605905	\N
312	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 11.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
313	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 15.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
314	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 14.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
315	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 11.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
316	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 16.25	f	\N	\N	2026-05-18 16:52:29.605905	\N
317	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 16.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
318	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 13.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
319	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 13.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
320	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 12.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
321	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 15.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
322	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 12.25	f	\N	\N	2026-05-18 16:52:29.605905	\N
323	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
324	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 12.47	f	\N	\N	2026-05-18 16:52:29.605905	\N
325	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 14.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
326	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
327	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 16.66	f	\N	\N	2026-05-18 16:52:29.605905	\N
328	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 14.39	f	\N	\N	2026-05-18 16:52:29.605905	\N
329	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 14.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
330	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 13.19	f	\N	\N	2026-05-18 16:52:29.605905	\N
331	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 16.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
332	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 13.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
333	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 12.80	f	\N	\N	2026-05-18 16:52:29.605905	\N
334	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 15.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
335	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 13.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
336	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 17.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
337	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
338	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 13.89	f	\N	\N	2026-05-18 16:52:29.605905	\N
339	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
340	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 16.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
341	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 15.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
342	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 13.64	f	\N	\N	2026-05-18 16:52:29.605905	\N
343	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 12.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
344	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 15.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
345	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 15.58	f	\N	\N	2026-05-18 16:52:29.605905	\N
346	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 15.89	f	\N	\N	2026-05-18 16:52:29.605905	\N
347	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 16.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
348	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 14.74	f	\N	\N	2026-05-18 16:52:29.605905	\N
349	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
350	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 16.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
351	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 11.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
352	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 14.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
353	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 14.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
354	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 13.27	f	\N	\N	2026-05-18 16:52:29.605905	\N
355	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 14.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
356	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
357	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 14.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
358	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 15.25	f	\N	\N	2026-05-18 16:52:29.605905	\N
359	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
360	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 11.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
361	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
362	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 12.40	f	\N	\N	2026-05-18 16:52:29.605905	\N
363	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 14.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
364	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 13.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
365	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 13.44	f	\N	\N	2026-05-18 16:52:29.605905	\N
366	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 13.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
367	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 15.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
368	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 12.17	f	\N	\N	2026-05-18 16:52:29.605905	\N
369	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 16.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
370	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
371	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 13.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
372	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 11.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
373	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 15.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
374	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 15.55	f	\N	\N	2026-05-18 16:52:29.605905	\N
375	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 12.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
376	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 14.91	f	\N	\N	2026-05-18 16:52:29.605905	\N
377	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 16.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
378	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.03	f	\N	\N	2026-05-18 16:52:29.605905	\N
379	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 13.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
380	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 14.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
381	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 13.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
382	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
383	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 16.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
384	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 13.87	f	\N	\N	2026-05-18 16:52:29.605905	\N
385	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 11.23	f	\N	\N	2026-05-18 16:52:29.605905	\N
386	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 14.10	f	\N	\N	2026-05-18 16:52:29.605905	\N
387	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 15.98	f	\N	\N	2026-05-18 16:52:29.605905	\N
388	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 14.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
389	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
390	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 14.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
391	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 13.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
392	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 16.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
393	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.07	f	\N	\N	2026-05-18 16:52:29.605905	\N
394	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 12.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
395	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 11.25	f	\N	\N	2026-05-18 16:52:29.605905	\N
396	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 15.76	f	\N	\N	2026-05-18 16:52:29.605905	\N
397	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 11.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
398	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 13.86	f	\N	\N	2026-05-18 16:52:29.605905	\N
399	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 16.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
400	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 11.67	f	\N	\N	2026-05-18 16:52:29.605905	\N
401	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 11.96	f	\N	\N	2026-05-18 16:52:29.605905	\N
402	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 13.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
403	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 15.24	f	\N	\N	2026-05-18 16:52:29.605905	\N
404	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 15.82	f	\N	\N	2026-05-18 16:52:29.605905	\N
405	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 15.04	f	\N	\N	2026-05-18 16:52:29.605905	\N
406	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 12.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
407	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 15.43	f	\N	\N	2026-05-18 16:52:29.605905	\N
408	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 14.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
409	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 14.53	f	\N	\N	2026-05-18 16:52:29.605905	\N
410	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 11.64	f	\N	\N	2026-05-18 16:52:29.605905	\N
411	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 12.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
412	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 11.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
413	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 14.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
414	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 16.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
415	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 14.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
416	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 12.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
417	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 13.18	f	\N	\N	2026-05-18 16:52:29.605905	\N
418	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 13.00	f	\N	\N	2026-05-18 16:52:29.605905	\N
419	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 13.27	f	\N	\N	2026-05-18 16:52:29.605905	\N
420	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 14.12	f	\N	\N	2026-05-18 16:52:29.605905	\N
421	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 15.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
422	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 16.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
423	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 17 est : 12.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
424	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 18 est : 16.54	f	\N	\N	2026-05-18 16:52:29.605905	\N
425	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 19 est : 14.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
426	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 20 est : 12.57	f	\N	\N	2026-05-18 16:52:29.605905	\N
427	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 21 est : 14.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
428	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 22 est : 16.67	f	\N	\N	2026-05-18 16:52:29.605905	\N
429	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 23 est : 16.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
430	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 24 est : 14.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
431	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 25 est : 12.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
432	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 26 est : 12.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
433	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 27 est : 15.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
434	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 4.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
435	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
436	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 4.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
437	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.11	f	\N	\N	2026-05-18 16:52:29.605905	\N
438	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
439	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
440	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.72	f	\N	\N	2026-05-18 16:52:29.605905	\N
441	116	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.69	f	\N	\N	2026-05-18 16:52:29.605905	\N
442	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
443	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
444	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
445	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.56	f	\N	\N	2026-05-18 16:52:29.605905	\N
446	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 7.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
447	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.40	f	\N	\N	2026-05-18 16:52:29.605905	\N
448	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
449	117	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.65	f	\N	\N	2026-05-18 16:52:29.605905	\N
450	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.50	f	\N	\N	2026-05-18 16:52:29.605905	\N
451	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.65	f	\N	\N	2026-05-18 16:52:29.605905	\N
452	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 6.08	f	\N	\N	2026-05-18 16:52:29.605905	\N
453	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
454	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 6.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
455	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.99	f	\N	\N	2026-05-18 16:52:29.605905	\N
456	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
457	118	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
458	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
459	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
460	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.12	f	\N	\N	2026-05-18 16:52:29.605905	\N
461	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.37	f	\N	\N	2026-05-18 16:52:29.605905	\N
462	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.43	f	\N	\N	2026-05-18 16:52:29.605905	\N
463	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.38	f	\N	\N	2026-05-18 16:52:29.605905	\N
464	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
465	119	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.22	f	\N	\N	2026-05-18 16:52:29.605905	\N
466	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
467	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
468	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.51	f	\N	\N	2026-05-18 16:52:29.605905	\N
469	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
470	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 6.30	f	\N	\N	2026-05-18 16:52:29.605905	\N
471	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.60	f	\N	\N	2026-05-18 16:52:29.605905	\N
472	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.42	f	\N	\N	2026-05-18 16:52:29.605905	\N
473	120	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 4.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
474	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
475	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.07	f	\N	\N	2026-05-18 16:52:29.605905	\N
476	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
477	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.78	f	\N	\N	2026-05-18 16:52:29.605905	\N
478	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.85	f	\N	\N	2026-05-18 16:52:29.605905	\N
479	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 7.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
480	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
481	121	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
482	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.95	f	\N	\N	2026-05-18 16:52:29.605905	\N
483	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
484	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.77	f	\N	\N	2026-05-18 16:52:29.605905	\N
485	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
486	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
487	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.20	f	\N	\N	2026-05-18 16:52:29.605905	\N
488	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.44	f	\N	\N	2026-05-18 16:52:29.605905	\N
489	122	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.22	f	\N	\N	2026-05-18 16:52:29.605905	\N
490	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.08	f	\N	\N	2026-05-18 16:52:29.605905	\N
491	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.05	f	\N	\N	2026-05-18 16:52:29.605905	\N
492	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.58	f	\N	\N	2026-05-18 16:52:29.605905	\N
493	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.21	f	\N	\N	2026-05-18 16:52:29.605905	\N
494	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.88	f	\N	\N	2026-05-18 16:52:29.605905	\N
495	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.12	f	\N	\N	2026-05-18 16:52:29.605905	\N
496	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.90	f	\N	\N	2026-05-18 16:52:29.605905	\N
497	123	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
498	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 4.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
499	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
500	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.70	f	\N	\N	2026-05-18 16:52:29.605905	\N
501	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 4.60	f	\N	\N	2026-05-18 16:52:29.605905	\N
502	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.65	f	\N	\N	2026-05-18 16:52:29.605905	\N
503	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.52	f	\N	\N	2026-05-18 16:52:29.605905	\N
504	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 4.92	f	\N	\N	2026-05-18 16:52:29.605905	\N
505	124	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.16	f	\N	\N	2026-05-18 16:52:29.605905	\N
506	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.97	f	\N	\N	2026-05-18 16:52:29.605905	\N
507	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.36	f	\N	\N	2026-05-18 16:52:29.605905	\N
508	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 6.19	f	\N	\N	2026-05-18 16:52:29.605905	\N
509	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.73	f	\N	\N	2026-05-18 16:52:29.605905	\N
510	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.94	f	\N	\N	2026-05-18 16:52:29.605905	\N
511	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.24	f	\N	\N	2026-05-18 16:52:29.605905	\N
512	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
513	125	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.91	f	\N	\N	2026-05-18 16:52:29.605905	\N
514	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.29	f	\N	\N	2026-05-18 16:52:29.605905	\N
515	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
516	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
517	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
518	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 6.34	f	\N	\N	2026-05-18 16:52:29.605905	\N
519	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.33	f	\N	\N	2026-05-18 16:52:29.605905	\N
520	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.26	f	\N	\N	2026-05-18 16:52:29.605905	\N
521	126	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.39	f	\N	\N	2026-05-18 16:52:29.605905	\N
522	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.13	f	\N	\N	2026-05-18 16:52:29.605905	\N
523	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.59	f	\N	\N	2026-05-18 16:52:29.605905	\N
524	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.83	f	\N	\N	2026-05-18 16:52:29.605905	\N
525	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.04	f	\N	\N	2026-05-18 16:52:29.605905	\N
526	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.84	f	\N	\N	2026-05-18 16:52:29.605905	\N
527	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.58	f	\N	\N	2026-05-18 16:52:29.605905	\N
528	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
529	127	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.93	f	\N	\N	2026-05-18 16:52:29.605905	\N
530	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 5.71	f	\N	\N	2026-05-18 16:52:29.605905	\N
531	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.09	f	\N	\N	2026-05-18 16:52:29.605905	\N
532	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
533	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.95	f	\N	\N	2026-05-18 16:52:29.605905	\N
534	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 6.02	f	\N	\N	2026-05-18 16:52:29.605905	\N
535	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.46	f	\N	\N	2026-05-18 16:52:29.605905	\N
536	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.64	f	\N	\N	2026-05-18 16:52:29.605905	\N
537	128	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.21	f	\N	\N	2026-05-18 16:52:29.605905	\N
538	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.66	f	\N	\N	2026-05-18 16:52:29.605905	\N
539	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
540	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.61	f	\N	\N	2026-05-18 16:52:29.605905	\N
541	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.57	f	\N	\N	2026-05-18 16:52:29.605905	\N
542	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 5.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
543	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.01	f	\N	\N	2026-05-18 16:52:29.605905	\N
544	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 5.87	f	\N	\N	2026-05-18 16:52:29.605905	\N
545	129	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 6.10	f	\N	\N	2026-05-18 16:52:29.605905	\N
546	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.07	f	\N	\N	2026-05-18 16:52:29.605905	\N
547	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 6.44	f	\N	\N	2026-05-18 16:52:29.605905	\N
548	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 5.14	f	\N	\N	2026-05-18 16:52:29.605905	\N
549	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 5.79	f	\N	\N	2026-05-18 16:52:29.605905	\N
550	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 4.81	f	\N	\N	2026-05-18 16:52:29.605905	\N
551	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 6.68	f	\N	\N	2026-05-18 16:52:29.605905	\N
552	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.91	f	\N	\N	2026-05-18 16:52:29.605905	\N
553	130	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.08	f	\N	\N	2026-05-18 16:52:29.605905	\N
554	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 28 est : 6.31	f	\N	\N	2026-05-18 16:52:29.605905	\N
555	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 29 est : 5.35	f	\N	\N	2026-05-18 16:52:29.605905	\N
556	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 30 est : 6.74	f	\N	\N	2026-05-18 16:52:29.605905	\N
557	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 31 est : 6.15	f	\N	\N	2026-05-18 16:52:29.605905	\N
558	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 32 est : 6.05	f	\N	\N	2026-05-18 16:52:29.605905	\N
559	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 33 est : 5.80	f	\N	\N	2026-05-18 16:52:29.605905	\N
560	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 34 est : 6.28	f	\N	\N	2026-05-18 16:52:29.605905	\N
561	131	GRADE_POSTED	Note Publiée	Votre note finale pour le module 35 est : 5.62	f	\N	\N	2026-05-18 16:52:29.605905	\N
562	20	GRADE_SUBMISSION	Grade submission window open	You can now submit S1 final grades through your Teacher dashboard.	f	\N	\N	2026-05-18 16:52:29.605905	/teacher/grades
563	20	ASSIGNMENT_SUBMITTED	New submission for TP1: Linked Lists	Lina Haddad submitted TP1.	f	assignments	1	2026-05-18 16:52:29.605905	/teacher/assignments/1
564	10	SYSTEM	Backup completed	Database backup finished successfully.	f	\N	\N	2026-05-18 16:52:29.605905	/admin/backups
565	100	ANNOUNCEMENT	New announcement: TP1 reminder	Reminder: TP1 due Friday May 25.	f	announcements	4	2026-05-18 16:52:29.605905	/announcements/4
566	116	ANNOUNCEMENT	New announcement: Final exam schedule	The final-exam schedule for S2 and S4 has been published.	f	announcements	3	2026-05-18 16:52:29.605905	/announcements/3
567	120	ASSIGNMENT_NEW	New assignment: OOP Project — Library Manager	Due June 10. Max points: 30.	f	assignments	5	2026-05-18 16:52:29.605905	/student/assignments/5
568	120	GRADE_PUBLISHED	Grade published for Algebra 3	Your final mark has been published.	t	grades	\N	2026-05-18 16:52:29.605905	/student/grades
\.


--
-- Data for Name: office_hours; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.office_hours (slot_id, teacher_id, day_of_week, start_time, end_time, location, updated_at, created_at) FROM stdin;
2	20	Saturday	11:30:00	13:00:00	A-101	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	20	Wednesday	11:30:00	13:00:00	A-101	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
4	21	Monday	11:30:00	13:00:00	B-204	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
5	21	Thursday	11:30:00	13:00:00	B-204	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
6	22	Tuesday	11:30:00	13:00:00	A-203	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
7	22	Wednesday	11:30:00	13:00:00	A-203	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
8	23	Wednesday	11:30:00	13:00:00	C-110	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: password_resets; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.password_resets (reset_id, user_id, token, expires_at, used, created_at) FROM stdin;
\.


--
-- Data for Name: resource_comments; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.resource_comments (comment_id, resource_id, user_id, content, created_at, updated_at) FROM stdin;
\.


--
-- Data for Name: reunion_attendees; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.reunion_attendees (reunion_id, user_id, attended, updated_at) FROM stdin;
\.


--
-- Data for Name: reunions; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.reunions (reunion_id, organizer_id, title, agenda, start_time, end_time, room_id, required_role, updated_at, created_at) FROM stdin;
\.


--
-- Data for Name: rooms; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.rooms (room_id, name, room_type, capacity, updated_at, has_projector, has_computers, is_deleted, deleted_at, deleted_by, created_at) FROM stdin;
1	Amphi A	AMPHITHEATER	200	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
2	Amphi B	AMPHITHEATER	150	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
3	TD-101	CLASSROOM	30	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
4	TD-102	CLASSROOM	30	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
5	TD-201	CLASSROOM	30	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
6	TD-202	CLASSROOM	30	2026-05-18 16:52:29.605905	t	f	f	\N	\N	2026-05-18 16:52:29.605905
7	Lab-CS-1	LAB	25	2026-05-18 16:52:29.605905	t	t	f	\N	\N	2026-05-18 16:52:29.605905
8	Lab-CS-2	LAB	25	2026-05-18 16:52:29.605905	t	t	f	\N	\N	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: sections; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.sections (section_id, year_id, specialty_id, name, updated_at, is_deleted, deleted_at, deleted_by, created_at, study_year) FROM stdin;
1	1	1	A	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905	1
2	1	1	B	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905	2
\.


--
-- Data for Name: specialties; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.specialties (specialty_id, name, updated_at, is_deleted, deleted_at, deleted_by, created_at) FROM stdin;
1	Computer Science	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: student_groups; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.student_groups (group_id, section_id, group_number, updated_at, is_deleted, deleted_at, deleted_by, created_at) FROM stdin;
1	1	1	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
2	1	2	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
3	2	1	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
4	2	2	2026-05-18 16:52:29.605905	f	\N	\N	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: student_profiles; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.student_profiles (user_id, group_id, has_repeated_before, enrollment_status, is_delegate, updated_at, student_id_number, section_id) FROM stdin;
100	1	f	ACTIVE	t	2026-05-18 16:52:29.605905	202500001	1
101	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500002	1
102	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500003	1
103	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500004	1
104	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500005	1
105	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500006	1
106	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500007	1
107	1	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500008	1
108	2	f	ACTIVE	t	2026-05-18 16:52:29.605905	202500009	1
109	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500010	1
110	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500011	1
111	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500012	1
112	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500013	1
113	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500014	1
114	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500015	1
115	2	f	ACTIVE	f	2026-05-18 16:52:29.605905	202500016	1
116	3	f	ACTIVE	t	2026-05-18 16:52:29.605905	202400001	2
117	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400002	2
118	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400003	2
119	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400004	2
120	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400005	2
121	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400006	2
122	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400007	2
123	3	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400008	2
124	4	f	ACTIVE	t	2026-05-18 16:52:29.605905	202400009	2
125	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400010	2
126	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400011	2
127	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400012	2
128	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400013	2
129	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400014	2
130	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400015	2
131	4	f	ACTIVE	f	2026-05-18 16:52:29.605905	202400016	2
4	\N	f	ACTIVE	f	2026-05-18 17:15:11.765581	STU-2026-0001	\N
\.


--
-- Data for Name: submission_participants; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.submission_participants (submission_id, student_id) FROM stdin;
\.


--
-- Data for Name: system_audit_logs; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.system_audit_logs (log_id, user_id, action_type, table_name, record_id, old_value, new_value, ip_address, created_at) FROM stdin;
1	2	UPDATE	uni_sys.users	4	{"bio": null, "role": "STUDENT", "email": "jdoe@student.university.edu", "address": null, "user_id": 4, "username": "john_student", "full_name": "John Doe", "is_active": true, "created_at": "2026-04-29T22:50:04.436171", "deleted_at": null, "deleted_by": null, "is_deleted": false, "last_login": null, "updated_at": "2026-05-16T22:52:27.170903", "phone_number": null, "profile_picture_url": null}	{"bio": null, "role": "STUDENT", "email": "jdoe@student.university.edu", "address": null, "user_id": 4, "username": "john_student", "full_name": "John Doe", "is_active": true, "created_at": "2026-04-29T22:50:04.436171", "deleted_at": null, "deleted_by": null, "is_deleted": false, "last_login": null, "updated_at": "2026-05-18T17:15:11.66946", "phone_number": null, "profile_picture_url": null}	0:0:0:0:0:0:0:1	2026-05-18 17:15:11.66946
\.


--
-- Data for Name: system_backups; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.system_backups (backup_id, performed_by, backup_date, file_name, status) FROM stdin;
\.


--
-- Data for Name: teacher_profiles; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.teacher_profiles (user_id, department, research_area, office_location, office_number, personal_website, bio_extended, updated_at, academic_rank, is_deleted, deleted_at, deleted_by, created_at) FROM stdin;
3	Mathematics	Artificial Intelligence	\N	\N	\N	\N	2026-04-29 22:55:17.895575	PERMANENT	f	\N	\N	2026-04-29 22:50:04.436171
20	Computer Science	Algorithms & Data Structures	Block A	A-101	\N	\N	2026-05-18 16:52:29.605905	PERMANENT	f	\N	\N	2026-05-18 16:52:29.605905
21	Mathematics	Analysis & Probability	Block B	B-204	\N	\N	2026-05-18 16:52:29.605905	PERMANENT	f	\N	\N	2026-05-18 16:52:29.605905
22	Computer Science	Operating Systems & Networks	Block A	A-203	\N	\N	2026-05-18 16:52:29.605905	PERMANENT	f	\N	\N	2026-05-18 16:52:29.605905
23	Humanities	History, Citizenship & Foreign Languages	Block C	C-110	\N	\N	2026-05-18 16:52:29.605905	ADJUNCT	f	\N	\N	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: timetable; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.timetable (slot_id, section_id, group_id, module_id, teacher_id, room_id, day_of_week, start_time, end_time, session_type, effective_from, effective_to, updated_at, created_at) FROM stdin;
2	1	\N	9	21	1	Monday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
3	1	1	9	21	3	Monday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
4	1	2	9	21	4	Monday	11:30:00	13:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
5	1	\N	10	20	1	Monday	13:00:00	14:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
6	1	1	10	20	3	Monday	14:45:00	16:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
7	1	2	10	20	4	Monday	16:30:00	18:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
8	1	1	10	20	7	Tuesday	08:00:00	09:30:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
9	1	2	10	20	8	Tuesday	09:45:00	11:15:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
10	1	\N	11	22	1	Tuesday	11:30:00	13:00:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
11	1	1	11	22	7	Tuesday	13:00:00	14:30:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
12	1	2	11	22	8	Tuesday	14:45:00	16:15:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
13	1	\N	12	23	1	Tuesday	16:30:00	18:00:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
14	1	\N	13	21	1	Wednesday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
15	1	1	13	21	3	Wednesday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
16	1	2	13	21	4	Wednesday	11:30:00	13:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
17	1	\N	14	22	1	Wednesday	13:00:00	14:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
18	1	1	14	22	7	Wednesday	14:45:00	16:15:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
19	1	2	14	22	8	Wednesday	16:30:00	18:00:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
20	1	\N	15	21	1	Thursday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
21	1	1	15	21	3	Thursday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
22	1	2	15	21	4	Thursday	11:30:00	13:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
23	1	\N	16	22	1	Thursday	13:00:00	14:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
24	1	1	16	22	3	Thursday	14:45:00	16:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
25	1	2	16	22	4	Thursday	16:30:00	18:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
26	2	\N	28	23	2	Monday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
27	2	\N	29	23	2	Monday	09:45:00	11:15:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
28	2	\N	30	20	2	Monday	11:30:00	13:00:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
29	2	3	30	20	5	Tuesday	11:30:00	13:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
30	2	4	30	20	6	Tuesday	13:00:00	14:30:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
31	2	\N	31	21	2	Monday	13:00:00	14:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
32	2	3	31	21	5	Monday	14:45:00	16:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
33	2	4	31	21	6	Monday	16:30:00	18:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
34	2	\N	32	21	2	Tuesday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
35	2	3	32	21	5	Tuesday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
36	2	4	32	21	6	Tuesday	14:45:00	16:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
37	2	\N	33	20	2	Tuesday	16:30:00	18:00:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
38	2	3	33	20	5	Wednesday	08:00:00	09:30:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
39	2	4	33	20	6	Wednesday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
40	2	3	33	20	7	Wednesday	11:30:00	13:00:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
41	2	4	33	20	8	Wednesday	13:00:00	14:30:00	PRACTICAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
42	2	\N	34	22	2	Thursday	08:00:00	09:30:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
43	2	3	34	22	5	Thursday	09:45:00	11:15:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
44	2	4	34	22	6	Thursday	11:30:00	13:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
45	2	\N	35	21	2	Wednesday	14:45:00	16:15:00	LECTURE	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
46	2	3	35	21	5	Wednesday	16:30:00	18:00:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
47	2	4	35	21	6	Thursday	13:00:00	14:30:00	TUTORIAL	2026-02-01	2026-06-30	2026-05-18 16:52:29.605905	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: user_preferences; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.user_preferences (user_id, dark_mode, language, notif_email, notif_push, updated_at) FROM stdin;
2	f	fr	t	f	2026-05-05 19:34:21.861999
3	f	fr	t	t	2026-05-06 09:28:17.891538
4	f	fr	t	f	2026-05-08 18:19:25.620346
10	f	en	t	t	2026-05-18 16:52:29.605905
11	f	en	t	t	2026-05-18 16:52:29.605905
20	f	en	t	t	2026-05-18 16:52:29.605905
21	f	en	t	t	2026-05-18 16:52:29.605905
22	f	en	t	t	2026-05-18 16:52:29.605905
23	f	en	t	t	2026-05-18 16:52:29.605905
100	f	en	t	t	2026-05-18 16:52:29.605905
101	f	en	t	t	2026-05-18 16:52:29.605905
102	f	en	t	t	2026-05-18 16:52:29.605905
103	f	en	t	t	2026-05-18 16:52:29.605905
104	f	en	t	t	2026-05-18 16:52:29.605905
105	f	en	t	t	2026-05-18 16:52:29.605905
106	f	en	t	t	2026-05-18 16:52:29.605905
107	f	en	t	t	2026-05-18 16:52:29.605905
108	f	en	t	t	2026-05-18 16:52:29.605905
109	f	en	t	t	2026-05-18 16:52:29.605905
110	f	en	t	t	2026-05-18 16:52:29.605905
111	f	en	t	t	2026-05-18 16:52:29.605905
112	f	en	t	t	2026-05-18 16:52:29.605905
113	f	en	t	t	2026-05-18 16:52:29.605905
114	f	en	t	t	2026-05-18 16:52:29.605905
115	f	en	t	t	2026-05-18 16:52:29.605905
116	f	en	t	t	2026-05-18 16:52:29.605905
117	f	en	t	t	2026-05-18 16:52:29.605905
118	f	en	t	t	2026-05-18 16:52:29.605905
119	f	en	t	t	2026-05-18 16:52:29.605905
120	f	en	t	t	2026-05-18 16:52:29.605905
121	f	en	t	t	2026-05-18 16:52:29.605905
122	f	en	t	t	2026-05-18 16:52:29.605905
123	f	en	t	t	2026-05-18 16:52:29.605905
124	f	en	t	t	2026-05-18 16:52:29.605905
125	f	en	t	t	2026-05-18 16:52:29.605905
126	f	en	t	t	2026-05-18 16:52:29.605905
127	f	en	t	t	2026-05-18 16:52:29.605905
128	f	en	t	t	2026-05-18 16:52:29.605905
129	f	en	t	t	2026-05-18 16:52:29.605905
130	f	en	t	t	2026-05-18 16:52:29.605905
131	f	en	t	t	2026-05-18 16:52:29.605905
\.


--
-- Data for Name: users; Type: TABLE DATA; Schema: uni_sys; Owner: -
--

COPY uni_sys.users (user_id, username, password_hash, role, full_name, email, phone_number, address, profile_picture_url, bio, updated_at, salt, is_active, last_login, is_deleted, deleted_at, created_at, deleted_by) FROM stdin;
10	admin_karim	$2b$10$aJkTxbbVg6YtSnoKUuLTFe8ZtR5lCZpT1K5Dq.WhXhhb3Jr9uIZBK	ADMIN	Karim Boudjema	karim.admin@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
11	admin_sarah	$2b$10$aJkTxbbVg6YtSnoKUuLTFe8ZtR5lCZpT1K5Dq.WhXhhb3Jr9uIZBK	ADMIN	Sarah Bennani	sarah.admin@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
20	teacher_amrani	$2b$10$p6XJKhaUgAyAwuW07E2iMOPKQhuBOftVpnQ/dD5IOvP4cZcE0wADa	TEACHER	Dr. Yacine Amrani	yacine.amrani@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
21	teacher_hadjri	$2b$10$p6XJKhaUgAyAwuW07E2iMOPKQhuBOftVpnQ/dD5IOvP4cZcE0wADa	TEACHER	Dr. Nadia Hadjri	nadia.hadjri@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
22	teacher_kaci	$2b$10$p6XJKhaUgAyAwuW07E2iMOPKQhuBOftVpnQ/dD5IOvP4cZcE0wADa	TEACHER	Dr. Rachid Kaci	rachid.kaci@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
23	teacher_zerrouk	$2b$10$p6XJKhaUgAyAwuW07E2iMOPKQhuBOftVpnQ/dD5IOvP4cZcE0wADa	TEACHER	Prof. Leila Zerrouk	leila.zerrouk@university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
100	st_amine_b	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Amine Belkacem	amine.belkacem@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
101	st_yasmine_d	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Yasmine Djellali	yasmine.djellali@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
102	st_mehdi_o	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Mehdi Ouali	mehdi.ouali@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
103	st_lina_h	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Lina Haddad	lina.haddad@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
104	st_sami_m	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Sami Meziane	sami.meziane@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
105	st_imen_z	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Imen Zidane	imen.zidane@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
106	st_walid_a	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Walid Arif	walid.arif@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
2	admin_user	$2a$10$szpI4ICu9bKesgU8Ui8vP.E7u6m5QPnfdmBMqU.t73Ot38Y.WGz2e	ADMIN	System Administrator	admin@university.edu	\N	\N	\N	\N	2026-05-05 19:34:41.678475	\N	t	\N	f	\N	2026-04-29 22:50:04.436171	\N
107	st_nour_k	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Nour Khalfi	nour.khalfi@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
108	st_ilyes_r	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Ilyes Rebbah	ilyes.rebbah@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
3	smith_teacher	$2a$10$92IXUNpkjO0rOQ5byMi.Ye4oKoEa3Ro9llC/.og/at2.uheWG/igi	TEACHER	Dr. Alice Smith	asmith@university.edu	\N	\N	/uploads/avatars/u3_1778186485576.png	\N	2026-05-07 22:41:25.566576	\N	t	\N	f	\N	2026-04-29 22:50:04.436171	\N
109	st_meriem_b	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Meriem Berrached	meriem.berrached@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
110	st_anis_c	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Anis Chaoui	anis.chaoui@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
111	st_sofia_l	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Sofia Lounis	sofia.lounis@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
112	st_rayan_t	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Rayan Tabet	rayan.tabet@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
113	st_amel_g	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Amel Ghazali	amel.ghazali@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
114	st_oussama_n	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Oussama Nehari	oussama.nehari@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
115	st_chaima_s	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Chaima Sahnoun	chaima.sahnoun@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
116	st_billal_f	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Billal Ferhat	billal.ferhat@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
117	st_kenza_b	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Kenza Boumediene	kenza.boumediene@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
118	st_riad_t	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Riad Taleb	riad.taleb@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
119	st_dounia_a	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Dounia Atallah	dounia.atallah@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
1	developer	$2a$10$92IXUNpkjO0rOQ5byMi.Ye4oKoEa3Ro9llC/.og/at2.uheWG/igi	DEVELOPER	System Developer	dev@universe.dz	\N	\N	\N	\N	2026-05-01 19:23:42.104819	\N	t	\N	f	\N	2026-04-29 22:36:49.037277	\N
120	st_hocine_m	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Hocine Mansouri	hocine.mansouri@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
121	st_salma_r	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Salma Rahmani	salma.rahmani@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
122	st_younes_b	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Younes Bouzid	younes.bouzid@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
123	st_amira_k	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Amira Kazi	amira.kazi@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
124	st_zakaria_h	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Zakaria Henni	zakaria.henni@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
125	st_inas_d	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Inas Drici	inas.drici@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
126	st_othmane_c	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Othmane Cherif	othmane.cherif@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
127	st_hiba_z	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Hiba Zaoui	hiba.zaoui@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
128	st_anouar_a	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Anouar Ait Ali	anouar.aitali@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
129	st_rahma_b	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Rahma Belmiloud	rahma.belmiloud@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
130	st_idir_k	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Idir Kheloufi	idir.kheloufi@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
131	st_celia_m	$2b$10$wgx22tWZl9rPYGzrOmNuTe6yxkkgkBy8Dzn9Dt3nyDJJnyV/9zhBm	STUDENT	Celia Mokrani	celia.mokrani@student.university.edu	\N	\N	\N	\N	2026-05-18 16:52:29.605905	\N	t	\N	f	\N	2026-05-18 16:52:29.605905	\N
4	john_student	$2a$10$Rv3kbbD6Vd4Ban2EhtNtn.qldf0sbg6YrWLIJ0R2qlnhT1VRl5p3a	STUDENT	John Doe	jdoe@student.university.edu	\N	\N	\N	\N	2026-05-18 17:15:11.66946	\N	t	\N	f	\N	2026-04-29 22:50:04.436171	\N
\.


--
-- Name: academic_years_year_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.academic_years_year_id_seq', 1, true);


--
-- Name: activity_sessions_session_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.activity_sessions_session_id_seq', 1, false);


--
-- Name: announcements_announcement_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.announcements_announcement_id_seq', 6, true);


--
-- Name: assignment_submissions_submission_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.assignment_submissions_submission_id_seq', 1, false);


--
-- Name: assignments_assignment_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.assignments_assignment_id_seq', 8, true);


--
-- Name: attendance_attendance_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.attendance_attendance_id_seq', 1, false);


--
-- Name: chat_channels_channel_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.chat_channels_channel_id_seq', 3, true);


--
-- Name: clubs_club_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.clubs_club_id_seq', 2, true);


--
-- Name: course_resources_resource_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.course_resources_resource_id_seq', 1, false);


--
-- Name: curriculum_curriculum_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.curriculum_curriculum_id_seq', 35, true);


--
-- Name: discussion_replies_reply_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.discussion_replies_reply_id_seq', 1, false);


--
-- Name: discussion_threads_thread_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.discussion_threads_thread_id_seq', 1, false);


--
-- Name: enrollments_enrollment_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.enrollments_enrollment_id_seq', 561, true);


--
-- Name: export_logs_export_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.export_logs_export_id_seq', 1, false);


--
-- Name: grade_history_history_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.grade_history_history_id_seq', 1, false);


--
-- Name: grade_submission_requests_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.grade_submission_requests_id_seq', 1, false);


--
-- Name: grades_grade_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.grades_grade_id_seq', 561, true);


--
-- Name: message_attachments_attachment_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.message_attachments_attachment_id_seq', 1, false);


--
-- Name: messages_message_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.messages_message_id_seq', 6, true);


--
-- Name: module_teachers_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.module_teachers_id_seq', 66, true);


--
-- Name: modules_module_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.modules_module_id_seq', 35, true);


--
-- Name: notifications_notification_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.notifications_notification_id_seq', 568, true);


--
-- Name: office_hours_slot_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.office_hours_slot_id_seq', 8, true);


--
-- Name: password_resets_reset_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.password_resets_reset_id_seq', 1, false);


--
-- Name: resource_comments_comment_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.resource_comments_comment_id_seq', 1, false);


--
-- Name: reunions_reunion_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.reunions_reunion_id_seq', 1, false);


--
-- Name: rooms_room_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.rooms_room_id_seq', 8, true);


--
-- Name: sections_section_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.sections_section_id_seq', 2, true);


--
-- Name: specialties_specialty_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.specialties_specialty_id_seq', 1, true);


--
-- Name: student_groups_group_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.student_groups_group_id_seq', 4, true);


--
-- Name: system_audit_logs_log_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.system_audit_logs_log_id_seq', 1, true);


--
-- Name: system_backups_backup_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.system_backups_backup_id_seq', 1, false);


--
-- Name: timetable_slot_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.timetable_slot_id_seq', 49, true);


--
-- Name: users_user_id_seq; Type: SEQUENCE SET; Schema: uni_sys; Owner: -
--

SELECT pg_catalog.setval('uni_sys.users_user_id_seq', 169, true);


--
-- Name: academic_years academic_years_label_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.academic_years
    ADD CONSTRAINT academic_years_label_key UNIQUE (label);


--
-- Name: academic_years academic_years_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.academic_years
    ADD CONSTRAINT academic_years_pkey PRIMARY KEY (year_id);


--
-- Name: activity_sessions activity_sessions_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_pkey PRIMARY KEY (session_id);


--
-- Name: activity_sessions activity_sessions_qr_token_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_qr_token_key UNIQUE (qr_token);


--
-- Name: announcement_reads announcement_reads_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcement_reads
    ADD CONSTRAINT announcement_reads_pkey PRIMARY KEY (announcement_id, user_id);


--
-- Name: announcements announcements_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_pkey PRIMARY KEY (announcement_id);


--
-- Name: assignment_submissions assignment_submissions_assignment_id_student_id_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions
    ADD CONSTRAINT assignment_submissions_assignment_id_student_id_key UNIQUE (assignment_id, student_id);


--
-- Name: assignment_submissions assignment_submissions_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions
    ADD CONSTRAINT assignment_submissions_pkey PRIMARY KEY (submission_id);


--
-- Name: assignments assignments_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignments
    ADD CONSTRAINT assignments_pkey PRIMARY KEY (assignment_id);


--
-- Name: attendance attendance_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance
    ADD CONSTRAINT attendance_pkey PRIMARY KEY (attendance_id);


--
-- Name: attendance attendance_session_id_student_id_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance
    ADD CONSTRAINT attendance_session_id_student_id_key UNIQUE (session_id, student_id);


--
-- Name: chat_channel_mutes chat_channel_mutes_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channel_mutes
    ADD CONSTRAINT chat_channel_mutes_pkey PRIMARY KEY (channel_id, user_id);


--
-- Name: chat_channels chat_channels_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channels
    ADD CONSTRAINT chat_channels_pkey PRIMARY KEY (channel_id);


--
-- Name: chat_members chat_members_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_members
    ADD CONSTRAINT chat_members_pkey PRIMARY KEY (channel_id, user_id);


--
-- Name: club_memberships club_memberships_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.club_memberships
    ADD CONSTRAINT club_memberships_pkey PRIMARY KEY (club_id, student_id);


--
-- Name: clubs clubs_name_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.clubs
    ADD CONSTRAINT clubs_name_key UNIQUE (name);


--
-- Name: clubs clubs_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.clubs
    ADD CONSTRAINT clubs_pkey PRIMARY KEY (club_id);


--
-- Name: course_resources course_resources_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.course_resources
    ADD CONSTRAINT course_resources_pkey PRIMARY KEY (resource_id);


--
-- Name: curriculum curriculum_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum
    ADD CONSTRAINT curriculum_pkey PRIMARY KEY (curriculum_id);


--
-- Name: curriculum curriculum_year_id_specialty_id_module_id_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum
    ADD CONSTRAINT curriculum_year_id_specialty_id_module_id_key UNIQUE (year_id, specialty_id, module_id);


--
-- Name: developer_profiles developer_profiles_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.developer_profiles
    ADD CONSTRAINT developer_profiles_pkey PRIMARY KEY (user_id);


--
-- Name: discussion_replies discussion_replies_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_replies
    ADD CONSTRAINT discussion_replies_pkey PRIMARY KEY (reply_id);


--
-- Name: discussion_reply_likes discussion_reply_likes_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_reply_likes
    ADD CONSTRAINT discussion_reply_likes_pkey PRIMARY KEY (reply_id, user_id);


--
-- Name: discussion_thread_mutes discussion_thread_mutes_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_thread_mutes
    ADD CONSTRAINT discussion_thread_mutes_pkey PRIMARY KEY (thread_id, user_id);


--
-- Name: discussion_threads discussion_threads_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_threads
    ADD CONSTRAINT discussion_threads_pkey PRIMARY KEY (thread_id);


--
-- Name: enrollments enrollments_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments
    ADD CONSTRAINT enrollments_pkey PRIMARY KEY (enrollment_id);


--
-- Name: enrollments enrollments_student_id_module_id_academic_year_id_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments
    ADD CONSTRAINT enrollments_student_id_module_id_academic_year_id_key UNIQUE (student_id, module_id, academic_year_id);


--
-- Name: export_logs export_logs_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.export_logs
    ADD CONSTRAINT export_logs_pkey PRIMARY KEY (export_id);


--
-- Name: grade_history grade_history_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_history
    ADD CONSTRAINT grade_history_pkey PRIMARY KEY (history_id);


--
-- Name: grade_submission_requests grade_submission_requests_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests
    ADD CONSTRAINT grade_submission_requests_pkey PRIMARY KEY (id);


--
-- Name: grades grades_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT grades_pkey PRIMARY KEY (grade_id);


--
-- Name: message_attachments message_attachments_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_attachments
    ADD CONSTRAINT message_attachments_pkey PRIMARY KEY (attachment_id);


--
-- Name: message_reads message_reads_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_reads
    ADD CONSTRAINT message_reads_pkey PRIMARY KEY (message_id, user_id);


--
-- Name: messages messages_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.messages
    ADD CONSTRAINT messages_pkey PRIMARY KEY (message_id);


--
-- Name: module_prerequisites module_prerequisites_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_prerequisites
    ADD CONSTRAINT module_prerequisites_pkey PRIMARY KEY (module_id, prereq_id);


--
-- Name: module_teachers module_teachers_module_id_teacher_id_session_type_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_teachers
    ADD CONSTRAINT module_teachers_module_id_teacher_id_session_type_key UNIQUE (module_id, teacher_id, session_type);


--
-- Name: module_teachers module_teachers_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_teachers
    ADD CONSTRAINT module_teachers_pkey PRIMARY KEY (id);


--
-- Name: modules modules_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.modules
    ADD CONSTRAINT modules_pkey PRIMARY KEY (module_id);


--
-- Name: notifications notifications_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.notifications
    ADD CONSTRAINT notifications_pkey PRIMARY KEY (notification_id);


--
-- Name: office_hours office_hours_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.office_hours
    ADD CONSTRAINT office_hours_pkey PRIMARY KEY (slot_id);


--
-- Name: password_resets password_resets_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.password_resets
    ADD CONSTRAINT password_resets_pkey PRIMARY KEY (reset_id);


--
-- Name: password_resets password_resets_token_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.password_resets
    ADD CONSTRAINT password_resets_token_key UNIQUE (token);


--
-- Name: resource_comments resource_comments_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.resource_comments
    ADD CONSTRAINT resource_comments_pkey PRIMARY KEY (comment_id);


--
-- Name: reunion_attendees reunion_attendees_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunion_attendees
    ADD CONSTRAINT reunion_attendees_pkey PRIMARY KEY (reunion_id, user_id);


--
-- Name: reunions reunions_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunions
    ADD CONSTRAINT reunions_pkey PRIMARY KEY (reunion_id);


--
-- Name: rooms rooms_name_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.rooms
    ADD CONSTRAINT rooms_name_key UNIQUE (name);


--
-- Name: rooms rooms_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.rooms
    ADD CONSTRAINT rooms_pkey PRIMARY KEY (room_id);


--
-- Name: sections sections_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections
    ADD CONSTRAINT sections_pkey PRIMARY KEY (section_id);


--
-- Name: sections sections_year_id_specialty_id_name_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections
    ADD CONSTRAINT sections_year_id_specialty_id_name_key UNIQUE (year_id, specialty_id, name);


--
-- Name: specialties specialties_name_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.specialties
    ADD CONSTRAINT specialties_name_key UNIQUE (name);


--
-- Name: specialties specialties_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.specialties
    ADD CONSTRAINT specialties_pkey PRIMARY KEY (specialty_id);


--
-- Name: student_groups student_groups_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_groups
    ADD CONSTRAINT student_groups_pkey PRIMARY KEY (group_id);


--
-- Name: student_groups student_groups_section_id_group_number_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_groups
    ADD CONSTRAINT student_groups_section_id_group_number_key UNIQUE (section_id, group_number);


--
-- Name: student_profiles student_profiles_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT student_profiles_pkey PRIMARY KEY (user_id);


--
-- Name: student_profiles student_profiles_student_id_number_key; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT student_profiles_student_id_number_key UNIQUE (student_id_number);


--
-- Name: submission_participants submission_participants_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.submission_participants
    ADD CONSTRAINT submission_participants_pkey PRIMARY KEY (submission_id, student_id);


--
-- Name: system_audit_logs system_audit_logs_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_audit_logs
    ADD CONSTRAINT system_audit_logs_pkey PRIMARY KEY (log_id);


--
-- Name: system_backups system_backups_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_backups
    ADD CONSTRAINT system_backups_pkey PRIMARY KEY (backup_id);


--
-- Name: teacher_profiles teacher_profiles_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.teacher_profiles
    ADD CONSTRAINT teacher_profiles_pkey PRIMARY KEY (user_id);


--
-- Name: timetable timetable_no_group_conflict; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_no_group_conflict EXCLUDE USING gist (group_id WITH =, day_of_week WITH =, uni_sys.make_immutable_tsrange(start_time, end_time) WITH &&) WHERE ((group_id IS NOT NULL));


--
-- Name: timetable timetable_no_room_conflict; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_no_room_conflict EXCLUDE USING gist (room_id WITH =, day_of_week WITH =, uni_sys.make_immutable_tsrange(start_time, end_time) WITH &&) WHERE ((room_id IS NOT NULL));


--
-- Name: timetable timetable_no_section_conflict; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_no_section_conflict EXCLUDE USING gist (section_id WITH =, day_of_week WITH =, uni_sys.make_immutable_tsrange(start_time, end_time) WITH &&) WHERE ((section_id IS NOT NULL));


--
-- Name: timetable timetable_no_teacher_conflict; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_no_teacher_conflict EXCLUDE USING gist (teacher_id WITH =, day_of_week WITH =, uni_sys.make_immutable_tsrange(start_time, end_time) WITH &&) WHERE ((teacher_id IS NOT NULL));


--
-- Name: timetable timetable_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_pkey PRIMARY KEY (slot_id);


--
-- Name: users unique_username; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.users
    ADD CONSTRAINT unique_username UNIQUE (username);


--
-- Name: grade_submission_requests uq_grade_request; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests
    ADD CONSTRAINT uq_grade_request UNIQUE (teacher_id, module_id, semester);


--
-- Name: grades uq_student_grade_semester; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT uq_student_grade_semester UNIQUE (student_id, module_id, year_id, semester);


--
-- Name: student_profiles uq_student_id_number; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT uq_student_id_number UNIQUE (student_id_number);


--
-- Name: office_hours uq_teacher_office_slot; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.office_hours
    ADD CONSTRAINT uq_teacher_office_slot UNIQUE (teacher_id, day_of_week, start_time);


--
-- Name: timetable uq_timetable_slot; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT uq_timetable_slot UNIQUE (section_id, module_id, teacher_id, room_id, day_of_week, start_time);


--
-- Name: user_preferences user_preferences_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.user_preferences
    ADD CONSTRAINT user_preferences_pkey PRIMARY KEY (user_id);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (user_id);


--
-- Name: idx_activity_sessions_not_cancelled; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_activity_sessions_not_cancelled ON uni_sys.activity_sessions USING btree (is_cancelled) WHERE (is_cancelled = false);


--
-- Name: idx_announce_broadcast; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_broadcast ON uni_sys.announcements USING btree (is_broadcast) WHERE (is_broadcast = true);


--
-- Name: idx_announce_group; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_group ON uni_sys.announcements USING btree (target_group_id);


--
-- Name: idx_announce_pinned; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_pinned ON uni_sys.announcements USING btree (is_pinned) WHERE (is_pinned = true);


--
-- Name: idx_announce_section; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_section ON uni_sys.announcements USING btree (target_section_id);


--
-- Name: idx_announce_specialty; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_specialty ON uni_sys.announcements USING btree (target_specialty_id);


--
-- Name: idx_announce_visibility; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announce_visibility ON uni_sys.announcements USING btree (visibility_level);


--
-- Name: idx_announcements_target_club_id; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_announcements_target_club_id ON uni_sys.announcements USING btree (target_club_id);


--
-- Name: idx_assignments_due_at; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_assignments_due_at ON uni_sys.assignments USING btree (due_at);


--
-- Name: idx_assignments_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_assignments_module ON uni_sys.assignments USING btree (module_id);


--
-- Name: idx_assignments_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_assignments_teacher ON uni_sys.assignments USING btree (teacher_id);


--
-- Name: idx_attendance_session; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_attendance_session ON uni_sys.attendance USING btree (session_id);


--
-- Name: idx_attendance_status; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_attendance_status ON uni_sys.attendance USING btree (status);


--
-- Name: idx_attendance_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_attendance_student ON uni_sys.attendance USING btree (student_id);


--
-- Name: idx_audit_action; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_audit_action ON uni_sys.system_audit_logs USING btree (action_type);


--
-- Name: idx_audit_created_desc; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_audit_created_desc ON uni_sys.system_audit_logs USING btree (created_at DESC);


--
-- Name: idx_audit_date; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_audit_date ON uni_sys.system_audit_logs USING btree (created_at);


--
-- Name: idx_audit_table; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_audit_table ON uni_sys.system_audit_logs USING btree (table_name);


--
-- Name: idx_audit_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_audit_user ON uni_sys.system_audit_logs USING btree (user_id);


--
-- Name: idx_chat_channel_mutes_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_chat_channel_mutes_user ON uni_sys.chat_channel_mutes USING btree (user_id);


--
-- Name: idx_club_memberships_student_id; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_club_memberships_student_id ON uni_sys.club_memberships USING btree (student_id);


--
-- Name: idx_clubs_president_id; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_clubs_president_id ON uni_sys.clubs USING btree (president_id);


--
-- Name: idx_course_resources_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_course_resources_module ON uni_sys.course_resources USING btree (module_id);


--
-- Name: idx_course_resources_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_course_resources_teacher ON uni_sys.course_resources USING btree (teacher_id);


--
-- Name: idx_curriculum_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_curriculum_module ON uni_sys.curriculum USING btree (module_id);


--
-- Name: idx_curriculum_year; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_curriculum_year ON uni_sys.curriculum USING btree (year_id);


--
-- Name: idx_disc_replies_author; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_disc_replies_author ON uni_sys.discussion_replies USING btree (author_id);


--
-- Name: idx_disc_replies_thread; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_disc_replies_thread ON uni_sys.discussion_replies USING btree (thread_id);


--
-- Name: idx_disc_threads_author; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_disc_threads_author ON uni_sys.discussion_threads USING btree (author_id);


--
-- Name: idx_disc_threads_created; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_disc_threads_created ON uni_sys.discussion_threads USING btree (created_at DESC);


--
-- Name: idx_disc_threads_tag; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_disc_threads_tag ON uni_sys.discussion_threads USING btree (tag);


--
-- Name: idx_discussion_thread_mutes_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_discussion_thread_mutes_user ON uni_sys.discussion_thread_mutes USING btree (user_id);


--
-- Name: idx_enrollments_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_enrollments_module ON uni_sys.enrollments USING btree (module_id);


--
-- Name: idx_enrollments_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_enrollments_student ON uni_sys.enrollments USING btree (student_id);


--
-- Name: idx_fk_activity_sessions_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_activity_sessions_teacher ON uni_sys.activity_sessions USING btree (teacher_id);


--
-- Name: idx_fk_attendance_session; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_attendance_session ON uni_sys.attendance USING btree (session_id);


--
-- Name: idx_fk_enrollments_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_enrollments_student ON uni_sys.enrollments USING btree (student_id);


--
-- Name: idx_fk_grades_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_grades_module ON uni_sys.grades USING btree (module_id);


--
-- Name: idx_fk_grades_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_grades_student ON uni_sys.grades USING btree (student_id);


--
-- Name: idx_fk_messages_channel; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_fk_messages_channel ON uni_sys.messages USING btree (channel_id);


--
-- Name: idx_grades_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_grades_module ON uni_sys.grades USING btree (module_id);


--
-- Name: idx_grades_not_deleted; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_grades_not_deleted ON uni_sys.grades USING btree (is_deleted) WHERE (is_deleted = false);


--
-- Name: idx_grades_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_grades_student ON uni_sys.grades USING btree (student_id);


--
-- Name: idx_grades_year; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_grades_year ON uni_sys.grades USING btree (year_id);


--
-- Name: idx_gsr_module_semester; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_gsr_module_semester ON uni_sys.grade_submission_requests USING btree (module_id, semester);


--
-- Name: idx_gsr_status; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_gsr_status ON uni_sys.grade_submission_requests USING btree (status);


--
-- Name: idx_gsr_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_gsr_teacher ON uni_sys.grade_submission_requests USING btree (teacher_id);


--
-- Name: idx_gsr_teacher_status; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_gsr_teacher_status ON uni_sys.grade_submission_requests USING btree (teacher_id, status);


--
-- Name: idx_message_reads_message; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_message_reads_message ON uni_sys.message_reads USING btree (message_id);


--
-- Name: idx_message_reads_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_message_reads_user ON uni_sys.message_reads USING btree (user_id);


--
-- Name: idx_messages_channel; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_messages_channel ON uni_sys.messages USING btree (channel_id);


--
-- Name: idx_messages_sender; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_messages_sender ON uni_sys.messages USING btree (sender_id);


--
-- Name: idx_notifications_read; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_notifications_read ON uni_sys.notifications USING btree (user_id, is_read);


--
-- Name: idx_notifications_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_notifications_user ON uni_sys.notifications USING btree (user_id);


--
-- Name: idx_notifications_user_created; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_notifications_user_created ON uni_sys.notifications USING btree (user_id, created_at DESC);


--
-- Name: idx_password_resets_token; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_password_resets_token ON uni_sys.password_resets USING btree (token);


--
-- Name: idx_password_resets_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_password_resets_user ON uni_sys.password_resets USING btree (user_id);


--
-- Name: idx_reply_likes_reply; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_reply_likes_reply ON uni_sys.discussion_reply_likes USING btree (reply_id);


--
-- Name: idx_reply_likes_user; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_reply_likes_user ON uni_sys.discussion_reply_likes USING btree (user_id);


--
-- Name: idx_sessions_finalized_endtime; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sessions_finalized_endtime ON uni_sys.activity_sessions USING btree (attendance_finalized, end_time);


--
-- Name: idx_sessions_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sessions_module ON uni_sys.activity_sessions USING btree (module_id);


--
-- Name: idx_sessions_room; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sessions_room ON uni_sys.activity_sessions USING btree (room_id);


--
-- Name: idx_sessions_start; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sessions_start ON uni_sys.activity_sessions USING btree (start_time);


--
-- Name: idx_sessions_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sessions_teacher ON uni_sys.activity_sessions USING btree (teacher_id);


--
-- Name: idx_sp_group; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_sp_group ON uni_sys.student_profiles USING btree (group_id);


--
-- Name: idx_student_profiles_card_id; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE UNIQUE INDEX idx_student_profiles_card_id ON uni_sys.student_profiles USING btree (student_id_number) WHERE (student_id_number IS NOT NULL);


--
-- Name: idx_subs_assignment; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_subs_assignment ON uni_sys.assignment_submissions USING btree (assignment_id);


--
-- Name: idx_subs_student; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_subs_student ON uni_sys.assignment_submissions USING btree (student_id);


--
-- Name: idx_teacher_profiles_department; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_teacher_profiles_department ON uni_sys.teacher_profiles USING btree (department);


--
-- Name: idx_timetable_day; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_timetable_day ON uni_sys.timetable USING btree (day_of_week);


--
-- Name: idx_timetable_module; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_timetable_module ON uni_sys.timetable USING btree (module_id);


--
-- Name: idx_timetable_room; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_timetable_room ON uni_sys.timetable USING btree (room_id);


--
-- Name: idx_timetable_section; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_timetable_section ON uni_sys.timetable USING btree (section_id);


--
-- Name: idx_timetable_teacher; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_timetable_teacher ON uni_sys.timetable USING btree (teacher_id);


--
-- Name: idx_users_active; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_users_active ON uni_sys.users USING btree (is_active) WHERE (is_active = true);


--
-- Name: idx_users_not_deleted; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_users_not_deleted ON uni_sys.users USING btree (is_deleted) WHERE (is_deleted = false);


--
-- Name: idx_users_role; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE INDEX idx_users_role ON uni_sys.users USING btree (role);


--
-- Name: users_active_email_idx; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE UNIQUE INDEX users_active_email_idx ON uni_sys.users USING btree (email) WHERE (is_deleted = false);


--
-- Name: users_active_username_idx; Type: INDEX; Schema: uni_sys; Owner: -
--

CREATE UNIQUE INDEX users_active_username_idx ON uni_sys.users USING btree (username) WHERE (is_deleted = false);


--
-- Name: enrollments trg_audit_enrollments; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_audit_enrollments BEFORE UPDATE ON uni_sys.enrollments FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_timestamp_and_audit('enrollment_id');


--
-- Name: grades trg_audit_grades; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_audit_grades BEFORE UPDATE ON uni_sys.grades FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_timestamp_and_audit('grade_id');


--
-- Name: student_profiles trg_audit_student_profiles; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_audit_student_profiles BEFORE UPDATE ON uni_sys.student_profiles FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_timestamp_and_audit('user_id');


--
-- Name: users trg_audit_users; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_audit_users BEFORE UPDATE ON uni_sys.users FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_timestamp_and_audit('user_id');


--
-- Name: grades trg_auto_grade; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_auto_grade BEFORE INSERT OR UPDATE ON uni_sys.grades FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_auto_grade();


--
-- Name: activity_sessions trg_check_session_conflict; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_check_session_conflict BEFORE INSERT OR UPDATE ON uni_sys.activity_sessions FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_check_session_conflict();


--
-- Name: grades trg_notify_grade; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_notify_grade AFTER INSERT OR UPDATE ON uni_sys.grades FOR EACH ROW EXECUTE FUNCTION uni_sys.fn_notify_grade_posted();


--
-- Name: academic_years trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.academic_years FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: announcements trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.announcements FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: chat_channels trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.chat_channels FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: chat_members trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.chat_members FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: club_memberships trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.club_memberships FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: clubs trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.clubs FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: course_resources trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.course_resources FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: curriculum trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.curriculum FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: messages trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.messages FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: module_prerequisites trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.module_prerequisites FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: modules trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.modules FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: office_hours trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.office_hours FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: resource_comments trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.resource_comments FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: reunion_attendees trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.reunion_attendees FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: reunions trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.reunions FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: rooms trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.rooms FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: sections trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.sections FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: specialties trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.specialties FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: student_groups trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.student_groups FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: teacher_profiles trg_set_timestamp; Type: TRIGGER; Schema: uni_sys; Owner: -
--

CREATE TRIGGER trg_set_timestamp BEFORE UPDATE ON uni_sys.teacher_profiles FOR EACH ROW EXECUTE FUNCTION uni_sys.update_timestamp();


--
-- Name: activity_sessions activity_sessions_group_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_group_id_fkey FOREIGN KEY (group_id) REFERENCES uni_sys.student_groups(group_id);


--
-- Name: activity_sessions activity_sessions_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: activity_sessions activity_sessions_room_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_room_id_fkey FOREIGN KEY (room_id) REFERENCES uni_sys.rooms(room_id);


--
-- Name: activity_sessions activity_sessions_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id);


--
-- Name: activity_sessions activity_sessions_timetable_slot_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.activity_sessions
    ADD CONSTRAINT activity_sessions_timetable_slot_id_fkey FOREIGN KEY (timetable_slot_id) REFERENCES uni_sys.timetable(slot_id) ON DELETE SET NULL;


--
-- Name: announcement_reads announcement_reads_announcement_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcement_reads
    ADD CONSTRAINT announcement_reads_announcement_id_fkey FOREIGN KEY (announcement_id) REFERENCES uni_sys.announcements(announcement_id) ON DELETE CASCADE;


--
-- Name: announcement_reads announcement_reads_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcement_reads
    ADD CONSTRAINT announcement_reads_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: announcements announcements_sender_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_sender_id_fkey FOREIGN KEY (sender_id) REFERENCES uni_sys.users(user_id);


--
-- Name: announcements announcements_target_club_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_target_club_id_fkey FOREIGN KEY (target_club_id) REFERENCES uni_sys.clubs(club_id) ON DELETE SET NULL;


--
-- Name: announcements announcements_target_group_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_target_group_id_fkey FOREIGN KEY (target_group_id) REFERENCES uni_sys.student_groups(group_id);


--
-- Name: announcements announcements_target_section_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_target_section_id_fkey FOREIGN KEY (target_section_id) REFERENCES uni_sys.sections(section_id);


--
-- Name: announcements announcements_target_specialty_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.announcements
    ADD CONSTRAINT announcements_target_specialty_id_fkey FOREIGN KEY (target_specialty_id) REFERENCES uni_sys.specialties(specialty_id) ON DELETE SET NULL;


--
-- Name: assignment_submissions assignment_submissions_assignment_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions
    ADD CONSTRAINT assignment_submissions_assignment_id_fkey FOREIGN KEY (assignment_id) REFERENCES uni_sys.assignments(assignment_id) ON DELETE CASCADE;


--
-- Name: assignment_submissions assignment_submissions_graded_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions
    ADD CONSTRAINT assignment_submissions_graded_by_fkey FOREIGN KEY (graded_by) REFERENCES uni_sys.users(user_id);


--
-- Name: assignment_submissions assignment_submissions_student_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignment_submissions
    ADD CONSTRAINT assignment_submissions_student_id_fkey FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id);


--
-- Name: assignments assignments_group_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignments
    ADD CONSTRAINT assignments_group_id_fkey FOREIGN KEY (group_id) REFERENCES uni_sys.student_groups(group_id);


--
-- Name: assignments assignments_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignments
    ADD CONSTRAINT assignments_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: assignments assignments_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.assignments
    ADD CONSTRAINT assignments_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id);


--
-- Name: attendance attendance_marked_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance
    ADD CONSTRAINT attendance_marked_by_fkey FOREIGN KEY (marked_by) REFERENCES uni_sys.users(user_id) ON DELETE SET NULL;


--
-- Name: attendance attendance_session_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance
    ADD CONSTRAINT attendance_session_id_fkey FOREIGN KEY (session_id) REFERENCES uni_sys.activity_sessions(session_id) ON DELETE CASCADE;


--
-- Name: attendance attendance_student_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.attendance
    ADD CONSTRAINT attendance_student_id_fkey FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: chat_channel_mutes chat_channel_mutes_channel_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channel_mutes
    ADD CONSTRAINT chat_channel_mutes_channel_fkey FOREIGN KEY (channel_id) REFERENCES uni_sys.chat_channels(channel_id) ON DELETE CASCADE;


--
-- Name: chat_channel_mutes chat_channel_mutes_user_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channel_mutes
    ADD CONSTRAINT chat_channel_mutes_user_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: chat_channels chat_channels_created_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channels
    ADD CONSTRAINT chat_channels_created_by_fkey FOREIGN KEY (created_by) REFERENCES uni_sys.users(user_id);


--
-- Name: chat_channels chat_channels_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_channels
    ADD CONSTRAINT chat_channels_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: chat_members chat_members_channel_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_members
    ADD CONSTRAINT chat_members_channel_id_fkey FOREIGN KEY (channel_id) REFERENCES uni_sys.chat_channels(channel_id);


--
-- Name: chat_members chat_members_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.chat_members
    ADD CONSTRAINT chat_members_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: club_memberships club_memberships_club_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.club_memberships
    ADD CONSTRAINT club_memberships_club_id_fkey FOREIGN KEY (club_id) REFERENCES uni_sys.clubs(club_id);


--
-- Name: club_memberships club_memberships_student_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.club_memberships
    ADD CONSTRAINT club_memberships_student_id_fkey FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id);


--
-- Name: clubs clubs_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.clubs
    ADD CONSTRAINT clubs_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: clubs clubs_president_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.clubs
    ADD CONSTRAINT clubs_president_id_fkey FOREIGN KEY (president_id) REFERENCES uni_sys.users(user_id) ON DELETE SET NULL;


--
-- Name: course_resources course_resources_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.course_resources
    ADD CONSTRAINT course_resources_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: course_resources course_resources_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.course_resources
    ADD CONSTRAINT course_resources_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: course_resources course_resources_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.course_resources
    ADD CONSTRAINT course_resources_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id);


--
-- Name: curriculum curriculum_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum
    ADD CONSTRAINT curriculum_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: curriculum curriculum_specialty_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum
    ADD CONSTRAINT curriculum_specialty_id_fkey FOREIGN KEY (specialty_id) REFERENCES uni_sys.specialties(specialty_id);


--
-- Name: curriculum curriculum_year_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.curriculum
    ADD CONSTRAINT curriculum_year_id_fkey FOREIGN KEY (year_id) REFERENCES uni_sys.academic_years(year_id);


--
-- Name: developer_profiles developer_profiles_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.developer_profiles
    ADD CONSTRAINT developer_profiles_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: discussion_replies discussion_replies_author_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_replies
    ADD CONSTRAINT discussion_replies_author_id_fkey FOREIGN KEY (author_id) REFERENCES uni_sys.users(user_id);


--
-- Name: discussion_replies discussion_replies_thread_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_replies
    ADD CONSTRAINT discussion_replies_thread_id_fkey FOREIGN KEY (thread_id) REFERENCES uni_sys.discussion_threads(thread_id) ON DELETE CASCADE;


--
-- Name: discussion_reply_likes discussion_reply_likes_reply_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_reply_likes
    ADD CONSTRAINT discussion_reply_likes_reply_id_fkey FOREIGN KEY (reply_id) REFERENCES uni_sys.discussion_replies(reply_id) ON DELETE CASCADE;


--
-- Name: discussion_reply_likes discussion_reply_likes_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_reply_likes
    ADD CONSTRAINT discussion_reply_likes_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: discussion_thread_mutes discussion_thread_mutes_thread_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_thread_mutes
    ADD CONSTRAINT discussion_thread_mutes_thread_fkey FOREIGN KEY (thread_id) REFERENCES uni_sys.discussion_threads(thread_id) ON DELETE CASCADE;


--
-- Name: discussion_thread_mutes discussion_thread_mutes_user_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_thread_mutes
    ADD CONSTRAINT discussion_thread_mutes_user_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: discussion_threads discussion_threads_author_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_threads
    ADD CONSTRAINT discussion_threads_author_id_fkey FOREIGN KEY (author_id) REFERENCES uni_sys.users(user_id);


--
-- Name: enrollments enrollments_academic_year_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments
    ADD CONSTRAINT enrollments_academic_year_id_fkey FOREIGN KEY (academic_year_id) REFERENCES uni_sys.academic_years(year_id) ON DELETE SET NULL;


--
-- Name: enrollments enrollments_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments
    ADD CONSTRAINT enrollments_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id) ON DELETE CASCADE;


--
-- Name: enrollments enrollments_student_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.enrollments
    ADD CONSTRAINT enrollments_student_id_fkey FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: export_logs export_logs_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.export_logs
    ADD CONSTRAINT export_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: submission_participants fk_part_student; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.submission_participants
    ADD CONSTRAINT fk_part_student FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: discussion_threads fk_threads_best_answer; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.discussion_threads
    ADD CONSTRAINT fk_threads_best_answer FOREIGN KEY (best_answer_reply_id) REFERENCES uni_sys.discussion_replies(reply_id) ON DELETE SET NULL;


--
-- Name: grade_history grade_history_changed_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_history
    ADD CONSTRAINT grade_history_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES uni_sys.users(user_id);


--
-- Name: grade_history grade_history_grade_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_history
    ADD CONSTRAINT grade_history_grade_id_fkey FOREIGN KEY (grade_id) REFERENCES uni_sys.grades(grade_id);


--
-- Name: grade_submission_requests grade_submission_requests_created_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests
    ADD CONSTRAINT grade_submission_requests_created_by_fkey FOREIGN KEY (created_by) REFERENCES uni_sys.users(user_id) ON DELETE SET NULL;


--
-- Name: grade_submission_requests grade_submission_requests_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests
    ADD CONSTRAINT grade_submission_requests_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id) ON DELETE CASCADE;


--
-- Name: grade_submission_requests grade_submission_requests_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grade_submission_requests
    ADD CONSTRAINT grade_submission_requests_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: grades grades_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT grades_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: grades grades_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT grades_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: grades grades_student_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT grades_student_id_fkey FOREIGN KEY (student_id) REFERENCES uni_sys.users(user_id);


--
-- Name: grades grades_year_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.grades
    ADD CONSTRAINT grades_year_id_fkey FOREIGN KEY (year_id) REFERENCES uni_sys.academic_years(year_id);


--
-- Name: message_attachments message_attachments_message_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_attachments
    ADD CONSTRAINT message_attachments_message_id_fkey FOREIGN KEY (message_id) REFERENCES uni_sys.messages(message_id) ON DELETE CASCADE;


--
-- Name: message_reads message_reads_message_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_reads
    ADD CONSTRAINT message_reads_message_fkey FOREIGN KEY (message_id) REFERENCES uni_sys.messages(message_id) ON DELETE CASCADE;


--
-- Name: message_reads message_reads_user_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.message_reads
    ADD CONSTRAINT message_reads_user_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: messages messages_channel_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.messages
    ADD CONSTRAINT messages_channel_id_fkey FOREIGN KEY (channel_id) REFERENCES uni_sys.chat_channels(channel_id) ON DELETE CASCADE;


--
-- Name: messages messages_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.messages
    ADD CONSTRAINT messages_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: messages messages_sender_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.messages
    ADD CONSTRAINT messages_sender_id_fkey FOREIGN KEY (sender_id) REFERENCES uni_sys.users(user_id);


--
-- Name: module_prerequisites module_prerequisites_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_prerequisites
    ADD CONSTRAINT module_prerequisites_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: module_prerequisites module_prerequisites_prereq_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_prerequisites
    ADD CONSTRAINT module_prerequisites_prereq_id_fkey FOREIGN KEY (prereq_id) REFERENCES uni_sys.modules(module_id);


--
-- Name: module_teachers module_teachers_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_teachers
    ADD CONSTRAINT module_teachers_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id) ON DELETE CASCADE;


--
-- Name: module_teachers module_teachers_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.module_teachers
    ADD CONSTRAINT module_teachers_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: notifications notifications_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.notifications
    ADD CONSTRAINT notifications_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: office_hours office_hours_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.office_hours
    ADD CONSTRAINT office_hours_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id);


--
-- Name: password_resets password_resets_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.password_resets
    ADD CONSTRAINT password_resets_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: resource_comments resource_comments_resource_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.resource_comments
    ADD CONSTRAINT resource_comments_resource_id_fkey FOREIGN KEY (resource_id) REFERENCES uni_sys.course_resources(resource_id) ON DELETE CASCADE;


--
-- Name: resource_comments resource_comments_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.resource_comments
    ADD CONSTRAINT resource_comments_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: reunion_attendees reunion_attendees_reunion_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunion_attendees
    ADD CONSTRAINT reunion_attendees_reunion_id_fkey FOREIGN KEY (reunion_id) REFERENCES uni_sys.reunions(reunion_id);


--
-- Name: reunion_attendees reunion_attendees_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunion_attendees
    ADD CONSTRAINT reunion_attendees_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: reunions reunions_organizer_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunions
    ADD CONSTRAINT reunions_organizer_id_fkey FOREIGN KEY (organizer_id) REFERENCES uni_sys.users(user_id);


--
-- Name: reunions reunions_room_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.reunions
    ADD CONSTRAINT reunions_room_id_fkey FOREIGN KEY (room_id) REFERENCES uni_sys.rooms(room_id);


--
-- Name: rooms rooms_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.rooms
    ADD CONSTRAINT rooms_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: sections sections_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections
    ADD CONSTRAINT sections_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: sections sections_specialty_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections
    ADD CONSTRAINT sections_specialty_id_fkey FOREIGN KEY (specialty_id) REFERENCES uni_sys.specialties(specialty_id);


--
-- Name: sections sections_year_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.sections
    ADD CONSTRAINT sections_year_id_fkey FOREIGN KEY (year_id) REFERENCES uni_sys.academic_years(year_id);


--
-- Name: specialties specialties_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.specialties
    ADD CONSTRAINT specialties_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: student_groups student_groups_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_groups
    ADD CONSTRAINT student_groups_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: student_groups student_groups_section_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_groups
    ADD CONSTRAINT student_groups_section_id_fkey FOREIGN KEY (section_id) REFERENCES uni_sys.sections(section_id);


--
-- Name: student_profiles student_profiles_group_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT student_profiles_group_id_fkey FOREIGN KEY (group_id) REFERENCES uni_sys.student_groups(group_id);


--
-- Name: student_profiles student_profiles_section_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT student_profiles_section_id_fkey FOREIGN KEY (section_id) REFERENCES uni_sys.sections(section_id);


--
-- Name: student_profiles student_profiles_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.student_profiles
    ADD CONSTRAINT student_profiles_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: system_audit_logs system_audit_logs_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_audit_logs
    ADD CONSTRAINT system_audit_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id);


--
-- Name: system_backups system_backups_performed_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.system_backups
    ADD CONSTRAINT system_backups_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES uni_sys.users(user_id);


--
-- Name: teacher_profiles teacher_profiles_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.teacher_profiles
    ADD CONSTRAINT teacher_profiles_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- Name: teacher_profiles teacher_profiles_user_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.teacher_profiles
    ADD CONSTRAINT teacher_profiles_user_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: timetable timetable_group_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_group_id_fkey FOREIGN KEY (group_id) REFERENCES uni_sys.student_groups(group_id) ON DELETE SET NULL;


--
-- Name: timetable timetable_module_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_module_id_fkey FOREIGN KEY (module_id) REFERENCES uni_sys.modules(module_id) ON DELETE CASCADE;


--
-- Name: timetable timetable_room_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_room_id_fkey FOREIGN KEY (room_id) REFERENCES uni_sys.rooms(room_id) ON DELETE SET NULL;


--
-- Name: timetable timetable_section_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_section_id_fkey FOREIGN KEY (section_id) REFERENCES uni_sys.sections(section_id) ON DELETE CASCADE;


--
-- Name: timetable timetable_teacher_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.timetable
    ADD CONSTRAINT timetable_teacher_id_fkey FOREIGN KEY (teacher_id) REFERENCES uni_sys.users(user_id) ON DELETE SET NULL;


--
-- Name: user_preferences user_preferences_user_id_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.user_preferences
    ADD CONSTRAINT user_preferences_user_id_fkey FOREIGN KEY (user_id) REFERENCES uni_sys.users(user_id) ON DELETE CASCADE;


--
-- Name: users users_deleted_by_fkey; Type: FK CONSTRAINT; Schema: uni_sys; Owner: -
--

ALTER TABLE ONLY uni_sys.users
    ADD CONSTRAINT users_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES uni_sys.users(user_id);


--
-- PostgreSQL database dump complete
--

\unrestrict taLuf8jC8oRGvqwOlznoXgs40tBsy1zuL5arcuDayXUSkRhdsgYLvra3CbkRe4g

