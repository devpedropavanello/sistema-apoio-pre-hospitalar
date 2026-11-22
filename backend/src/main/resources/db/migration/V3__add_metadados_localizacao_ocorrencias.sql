ALTER TABLE ocorrencias
    ADD COLUMN precisao_metros      DOUBLE PRECISION,
    ADD COLUMN origem_coordenadas   VARCHAR(16),
    ADD COLUMN origem_endereco      VARCHAR(24),
    ADD COLUMN endereco_confirmado  BOOLEAN,
    ADD COLUMN dispositivo_no_local BOOLEAN;

ALTER TABLE ocorrencias
    ADD CONSTRAINT ck_ocorrencias_precisao_metros
        CHECK (precisao_metros IS NULL
            OR (precisao_metros >= 0 AND precisao_metros < 'Infinity'::DOUBLE PRECISION)),

    ADD CONSTRAINT ck_ocorrencias_origem_coordenadas
        CHECK (origem_coordenadas IS NULL OR origem_coordenadas IN ('DISPOSITIVO')),

    ADD CONSTRAINT ck_ocorrencias_origem_endereco
        CHECK (origem_endereco IS NULL OR origem_endereco IN ('MANUAL', 'SUGESTAO', 'SUGESTAO_CORRIGIDA')),

    ADD CONSTRAINT ck_ocorrencias_origem_coordenadas_exige_coordenadas
        CHECK (origem_coordenadas IS NULL OR (latitude IS NOT NULL AND longitude IS NOT NULL)),

    ADD CONSTRAINT ck_ocorrencias_origem_coordenadas_exige_dispositivo_no_local
        CHECK (origem_coordenadas IS NULL OR dispositivo_no_local IS TRUE),

    ADD CONSTRAINT ck_ocorrencias_precisao_exige_origem_dispositivo
        CHECK (precisao_metros IS NULL
            OR (latitude IS NOT NULL
                AND longitude IS NOT NULL
                AND (origem_coordenadas = 'DISPOSITIVO') IS TRUE)),

    ADD CONSTRAINT ck_ocorrencias_origem_endereco_exige_endereco
        CHECK (origem_endereco IS NULL
            OR (endereco_informado IS NOT NULL
                AND BTRIM(endereco_informado,
                          U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                    <> '')),

    ADD CONSTRAINT ck_ocorrencias_endereco_confirmado_exige_endereco
        CHECK (endereco_confirmado IS NULL
            OR (endereco_informado IS NOT NULL
                AND BTRIM(endereco_informado,
                          U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                    <> '')),

    ADD CONSTRAINT ck_ocorrencias_dispositivo_fora_do_local
        CHECK (dispositivo_no_local IS NOT FALSE
            OR (endereco_informado IS NOT NULL
                AND BTRIM(endereco_informado,
                          U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                    <> ''
                AND latitude IS NULL
                AND longitude IS NULL
                AND precisao_metros IS NULL
                AND origem_coordenadas IS NULL));
