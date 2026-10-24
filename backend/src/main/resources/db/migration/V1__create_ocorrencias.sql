CREATE TABLE ocorrencias
(
    id                 UUID             NOT NULL,
    descricao          TEXT             NOT NULL,
    telefone_contato   VARCHAR(16)      NOT NULL,
    latitude           DOUBLE PRECISION,
    longitude          DOUBLE PRECISION,
    endereco_informado TEXT,
    status             VARCHAR(20)      NOT NULL,
    registrada_em      TIMESTAMPTZ(6)   NOT NULL,

    CONSTRAINT pk_ocorrencias PRIMARY KEY (id),

    CONSTRAINT ck_ocorrencias_descricao
        CHECK (CHAR_LENGTH(descricao) BETWEEN 1 AND 4000 AND BTRIM(descricao) <> ''),

    CONSTRAINT ck_ocorrencias_telefone_contato
        CHECK (telefone_contato ~ '^[+][1-9][0-9]{1,14}$'),

    CONSTRAINT ck_ocorrencias_status
        CHECK (status IN ('RECEBIDA')),

    CONSTRAINT ck_ocorrencias_coordenadas_em_par
        CHECK ((latitude IS NULL) = (longitude IS NULL)),

    CONSTRAINT ck_ocorrencias_latitude
        CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),

    CONSTRAINT ck_ocorrencias_longitude
        CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180),

    CONSTRAINT ck_ocorrencias_endereco_informado
        CHECK (endereco_informado IS NULL
            OR (CHAR_LENGTH(endereco_informado) BETWEEN 1 AND 500 AND BTRIM(endereco_informado) <> '')),

    CONSTRAINT ck_ocorrencias_localizacao_obrigatoria
        CHECK ((latitude IS NOT NULL AND longitude IS NOT NULL) OR endereco_informado IS NOT NULL),

    CONSTRAINT ck_ocorrencias_registrada_em_finita
        CHECK (ISFINITE(registrada_em))
);
