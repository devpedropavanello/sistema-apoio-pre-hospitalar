CREATE TABLE ocorrencia_idempotencias
(
    chave         UUID        NOT NULL,
    versao_hash   INTEGER     NOT NULL,
    hash_comando  VARCHAR(64) NOT NULL,
    ocorrencia_id UUID        NOT NULL,

    CONSTRAINT pk_ocorrencia_idempotencias PRIMARY KEY (chave),

    CONSTRAINT uk_ocorrencia_idempotencias_ocorrencia_id UNIQUE (ocorrencia_id),

    CONSTRAINT ck_ocorrencia_idempotencias_versao_hash
        CHECK (versao_hash > 0),

    CONSTRAINT ck_ocorrencia_idempotencias_hash_comando
        CHECK (hash_comando ~ '^[0-9a-f]{64}$'),

    CONSTRAINT fk_ocorrencia_idempotencias_ocorrencia
        FOREIGN KEY (ocorrencia_id) REFERENCES ocorrencias (id)
            DEFERRABLE INITIALLY DEFERRED
);
