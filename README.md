# CineStream API

## Armazenamento S3 de arquivos

O módulo `com.example.cinestream.armazenamento` gerencia o armazenamento de arquivos em um bucket compatível com Amazon S3 sem persistir binários no PostgreSQL. Os arquivos genéricos usam chaves UUID sob o prefixo `arquivos/`; os avatares de perfil continuam utilizando o fluxo determinístico em `PerfilAvatarController` e `PerfilAvatarService`.

### Tecnologias e arquitetura

- Java 17, Spring Boot 4.1.1, Spring MVC e AWS SDK for Java v2 (`software.amazon.awssdk:s3` 2.20.0).
- `S3Properties` lê as propriedades `app.s3.*` configuradas em `application.properties`.
- `S3Config` instancia o `S3Client` com suporte a `endpointOverride` + `forcePathStyle` (para provedores S3 compatíveis como Neon Object Storage, MinIO ou LocalStack) e credenciais estáticas ou cadeia padrão da AWS (`DefaultCredentialsProvider`).
- `ArquivoS3Controller` valida entrada multipart, tamanho máximo e disponibilidade do bucket, além de aplicar cabeçalhos de segurança (`X-Content-Type-Options: nosniff` e `Content-Security-Policy: sandbox; default-src 'none'`).
- `ArmazenamentoS3Service` encapsula `PutObject`, `HeadObject`, `DeleteObject` e `GetObjectAsBytes`, traduzindo `S3Exception` (403/404) e `SdkException` (502) em `ResponseStatusException`.
- `ApiExceptionHandler` padroniza as respostas de erro HTTP no envelope `{ timestamp, status, error, message }`.

```text
cliente multipart ──> ArquivoS3Controller ──> ArmazenamentoS3Service ──> bucket S3
                         │                            │
                         └── JSON / bytes + headers   └── AWS S3 ou endpoint compatível
```

### Configuração local e segurança

1. Copie `.env.example` para `.env` e preencha as credenciais do PostgreSQL e do bucket S3.
2. Configure `S3_BUCKET` e `AWS_REGION`. Para provedores S3 compatíveis, informe também `AWS_ENDPOINT_URL_S3` (ou `S3_ENDPOINT`).
3. Execute a API localmente com `./mvnw spring-boot:run` (Windows: `.\mvnw.cmd spring-boot:run`).
4. A documentação OpenAPI fica disponível em `/swagger-ui.html` e `/v3/api-docs`.

| Variável | Uso | Padrão |
|---|---|---|
| `S3_BUCKET` | Bucket de destino | vazio (rotas de arquivo respondem `503`) |
| `AWS_REGION` | Região AWS | `us-east-2` |
| `AWS_ENDPOINT_URL_S3` | Endpoint S3 compatível (Neon, MinIO, LocalStack) | vazio (AWS padrão) |
| `AWS_ACCESS_KEY_ID` | Access key estática opcional | vazio (cadeia padrão AWS) |
| `AWS_SECRET_ACCESS_KEY` | Secret key estática opcional | vazio |
| `AWS_SESSION_TOKEN` | Token opcional para credenciais temporárias (STS) | vazio |
| `S3_PUBLIC_BASE_URL` | Base pública opcional (usada no fluxo de avatar) | vazio |
| `S3_MAX_BYTES` | Tamanho máximo por arquivo em bytes | `5242880` (5 MiB) |

**Cuidados com credenciais:** nunca versione `.env`, chaves AWS ou tokens em commits, coleções Postman ou capturas de tela. O arquivo `.env` está listado no `.gitignore`; utilize `.env.example` apenas como modelo sem segredos.

**Permissões mínimas do bucket:** o cliente S3 precisa de `s3:PutObject`, `s3:GetObject` e `s3:DeleteObject` no bucket/prefixo `arquivos/`. A checagem via `HeadObject` antes da exclusão também requer permissão de leitura (`s3:GetObject`). Mantenha o bucket privado sempre que possível.

### Contratos HTTP

#### 1. Upload de arquivo

- **Método:** `POST`
- **URL:** `/arquivos`
- **Headers:** `Content-Type: multipart/form-data`
- **Corpo:** campo multipart `arquivo` (tipo file)
- **Exemplo (`curl`):** `curl -F "arquivo=@./amostra.txt;type=text/plain" http://localhost:8080/arquivos`
- **Resposta de sucesso (`201 Created`):**

```json
{
  "chave": "arquivos/1aa9abef-a284-4ccf-94ae-f41e77d49c76",
  "contentType": "text/plain",
  "tamanho": 27
}
```

#### 2. Download de arquivo

- **Método:** `GET`
- **URL:** `/arquivos/{id}`
- **Headers:** nenhum especial
- **Parâmetro de rota:** `id` (UUID retornado no upload, sem o prefixo `arquivos/`)
- **Exemplo (`curl`):** `curl -OJ http://localhost:8080/arquivos/1aa9abef-a284-4ccf-94ae-f41e77d49c76`
- **Resposta de sucesso (`200 OK`):** bytes do arquivo com `Content-Type` armazenado, `Content-Length`, `Content-Disposition: attachment; filename="<id>"`, `X-Content-Type-Options: nosniff` e `Content-Security-Policy: sandbox; default-src 'none'`.

#### 3. Visualização / leitura segura

- **Método:** `GET`
- **URL:** `/arquivos/{id}/visualizar`
- **Headers:** nenhum especial
- **Parâmetro de rota:** `id` (UUID retornado no upload)
- **Exemplo (`curl`):** `curl -i http://localhost:8080/arquivos/1aa9abef-a284-4ccf-94ae-f41e77d49c76/visualizar`
- **Resposta de sucesso (`200 OK`):** exibe `Content-Disposition: inline` para tipos seguros (`image/png`, `image/jpeg`, `image/gif`, `image/webp`, `text/plain`, `application/pdf`). Tipos potencialmente ativos (como `text/html`) são forçados como `attachment`, sempre com `X-Content-Type-Options: nosniff` e `Content-Security-Policy: sandbox; default-src 'none'`.

#### 4. Exclusão de arquivo

- **Método:** `DELETE`
- **URL:** `/arquivos/{id}`
- **Headers:** nenhum especial
- **Parâmetro de rota:** `id` (UUID retornado no upload)
- **Exemplo (`curl`):** `curl -X DELETE http://localhost:8080/arquivos/1aa9abef-a284-4ccf-94ae-f41e77d49c76`
- **Resposta de sucesso (`204 No Content`):** corpo vazio.

#### Respostas de erro padronizadas

| Status | Cenário |
|---|---|
| `400 Bad Request` | Multipart ausente/inválido, arquivo vazio ou UUID malformado |
| `403 Forbidden` | Provedor S3 negou permissão (`AccessDenied`) |
| `404 Not Found` | Arquivo não encontrado no bucket (`NoSuchKey` / `NotFound`) |
| `413 Payload Too Large` | Arquivo excede o limite configurado em `S3_MAX_BYTES` |
| `502 Bad Gateway` | Falha de conexão ou erro não classificado do SDK/provedor S3 |
| `503 Service Unavailable` | `S3_BUCKET` não está configurado |

Exemplo real observado após exclusão (`GET /arquivos/1aa9abef-a284-4ccf-94ae-f41e77d49c76`):

```json
{
  "timestamp": "2026-12-03T11:01:55.822445500Z",
  "status": 404,
  "error": "Not Found",
  "message": "Arquivo nao encontrado."
}
```

### Postman e evidências de execução

A coleção importável está em [`postman/cinestream-s3.postman_collection.json`](postman/cinestream-s3.postman_collection.json), configurada com as variáveis `baseUrl` (`http://localhost:8080`) e `arquivoId` (preenchida automaticamente pelo script de teste do upload). Execute na ordem: **Upload - 201**, **Download - 200**, **Visualizacao - 200**, **Delete - 204** e **Download ausente - 404**.

- **Validação HTTP real em execução local:** todos os 5 fluxos foram executados contra `http://localhost:8080/arquivos` conectado ao bucket S3 configurado no `.env`, com registro completo das respostas em [`docs/evidencias/s3-live-http-report.txt`](docs/evidencias/s3-live-http-report.txt).
- **Observação sobre capturas do Postman:** não há capturas de tela da interface gráfica do Postman Desktop anexadas nesta entrega porque a execução automatizada no ambiente foi realizada via CLI sem interface gráfica de captura; importe [`postman/cinestream-s3.postman_collection.json`](postman/cinestream-s3.postman_collection.json) no Postman Desktop para reproduzir os mesmos testes visualmente.

### Testes automatizados e execução

| Classe | Objetivo | Cenários validados |
|---|---|---|
| `ArmazenamentoS3ServiceTest` | Testes unitários do serviço S3 com `S3Client` mockado | Envio e metadados (`bucket`, `key`, `contentType`), permissão negada (`403`) e falha de conexão (`502`) no upload, exclusão com `HeadObject` + `DeleteObject`, `404` e `403` na exclusão, download de bytes/MIME, `404`, `403` e `502` no download |
| `ArquivoS3ControllerTest` | Testes unitários e `MockMvc` do controller + `ApiExceptionHandler` | Upload com chave UUID e tamanho, rejeição de arquivo vazio (`400`), limite de tamanho (`413`), bucket não configurado (`503`), download com `attachment` e `nosniff`, visualização `inline` com `CSP sandbox`, HTML forçado como `attachment`, fallback de MIME inválido, chave confinada na exclusão e envelopes `404` / `403` |
| `CinestreamApplicationTests` | Smoke test de contexto Spring | Inicialização completa da aplicação e conexão ao PostgreSQL configurado |

**Comandos para executar:**

- Testes focados do módulo S3: `.\mvnw.cmd "-Dtest=ArmazenamentoS3ServiceTest,ArquivoS3ControllerTest" test` (Linux/macOS: `./mvnw -Dtest=ArmazenamentoS3ServiceTest,ArquivoS3ControllerTest test`)
- Suíte completa e empacotamento: `.\mvnw.cmd verify` (Linux/macOS: `./mvnw verify`)

**Resultados efetivamente obtidos (03/12/2026):**

- `ArmazenamentoS3ServiceTest`: 10 executados, 0 falhas, 0 erros, 0 ignorados.
- `ArquivoS3ControllerTest`: 11 executados, 0 falhas, 0 erros, 0 ignorados.
- `CinestreamApplicationTests`: 1 executado, 0 falhas, 0 erros, 0 ignorados.
- Total na suíte `.\mvnw.cmd verify`: **22 testes executados, 0 falhas, 0 erros, 0 ignorados — `BUILD SUCCESS`** (executado em cópia temporária `%TEMP%\cinestream-build` por bloqueio de escrita no diretório `target` do workspace). Registro salvo em [`docs/evidencias/s3-test-report.txt`](docs/evidencias/s3-test-report.txt).
