ALTER TABLE ocorrencias
    ADD COLUMN avaliacao_observacoes TEXT,
    ADD COLUMN avaliada_em           TIMESTAMPTZ(6),
    ADD COLUMN avaliador_issuer      TEXT,
    ADD COLUMN avaliador_subject     TEXT,
    ADD COLUMN avaliador_papel       TEXT;

ALTER TABLE ocorrencias
    DROP CONSTRAINT ck_ocorrencias_status,

    ADD CONSTRAINT ck_ocorrencias_status
        CHECK (status IN ('RECEBIDA', 'AVALIADA')),

    ADD CONSTRAINT ck_ocorrencias_recebida_sem_avaliacao
        CHECK (status <> 'RECEBIDA'
            OR (avaliacao_observacoes IS NULL
                AND avaliada_em IS NULL
                AND avaliador_issuer IS NULL
                AND avaliador_subject IS NULL
                AND avaliador_papel IS NULL)),

    ADD CONSTRAINT ck_ocorrencias_avaliada_com_avaliacao
        CHECK (status <> 'AVALIADA'
            OR (avaliacao_observacoes IS NOT NULL
                AND avaliada_em IS NOT NULL
                AND avaliador_issuer IS NOT NULL
                AND avaliador_subject IS NOT NULL
                AND avaliador_papel IS NOT NULL)),

    ADD CONSTRAINT ck_ocorrencias_avaliacao_observacoes
        CHECK (avaliacao_observacoes IS NULL
            OR (CHAR_LENGTH(avaliacao_observacoes) BETWEEN 1 AND 4000
                AND BTRIM(avaliacao_observacoes,
                          U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                    = avaliacao_observacoes)),

    ADD CONSTRAINT ck_ocorrencias_avaliador_issuer
        CHECK (avaliador_issuer IS NULL
            OR BTRIM(avaliador_issuer,
                     U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                <> ''),

    ADD CONSTRAINT ck_ocorrencias_avaliador_subject
        CHECK (avaliador_subject IS NULL
            OR (CHAR_LENGTH(avaliador_subject) <= 255
                AND BTRIM(avaliador_subject,
                          U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000')
                    <> '')),

    ADD CONSTRAINT ck_ocorrencias_avaliador_papel
        CHECK (avaliador_papel IS NULL OR avaliador_papel = 'REGULADOR'),

    ADD CONSTRAINT ck_ocorrencias_avaliada_em_finita
        CHECK (avaliada_em IS NULL OR ISFINITE(avaliada_em)),

    ADD CONSTRAINT ck_ocorrencias_avaliada_em_posterior_ao_registro
        CHECK (avaliada_em IS NULL OR avaliada_em >= registrada_em);
