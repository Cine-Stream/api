# CineStream API

## Armazenamento S3 de arquivos

O módulo guarda arquivos no bucket configurado sem gravar o conteúdo no PostgreSQL. Os arquivos genéricos usam chaves UUID sob `arquivos/`; avatares continuam usando o fluxo de perfil existente e suas chaves determinísticas.

### Tecnologias e arquitetura

- Java 17, Spring Boot 4, Spring MVC e AWS SDK for Java v2 (`S3Client`).
- `S3Properties` lê as propriedades `app.s3.*`; `S3Config` monta o cliente AWS com endpoint opcional e credenciais padrão da cadeia AWS ou chaves estáticas.
- `ArquivoS3Controller` valida a requisição HTTP e monta respostas. `ArmazenamentoS3Service` centraliza chamadas S3 e converte falhas do provedor em status HTTP.
- O upload usa `PutObject`; download e leitura usam `GetObjectAsBytes`; exclusão verifica existência por `HeadObject` antes de `DeleteObject`.
- O limite padrão de 5 MiB mantém o download em memória limitado. Ajuste o limite com cuidado se aumentar os tamanhos aceitos.

```text
cliente multipart ──> ArquivoS3Controller ──> ArmazenamentoS3Service ──> bucket
                         │                            │
                         └── JSON/metadados           └── AWS S3 ou endpoint compatível
```

### Configuração local

1. Copie `.env.example` para `.env` e preencha as configurações do banco e, se necessário, do S3.
2. Configure o bucket e a região. Para S3 compatível, informe também o endpoint.
3. Inicie a API com `./mvnw spring-boot:run` (Windows: `mvnw.cmd spring-boot:run`). A aplicação espera o PostgreSQL configurado no arquivo local.
4. A documentação OpenAPI fica em `/swagger-ui.html` e `/v3/api-docs`.

| Variável | Uso | Padrão |
|---|---|---|
| `S3_BUCKET` | Bucket de destino | vazio (rotas de arquivo respondem 503) |
| `AWS_REGION` | Região AWS | `us-east-2` |
| `AWS_ENDPOINT_URL_S3` | Endpoint S3 compatível, por exemplo MinIO/LocalStack/Neon | vazio (AWS padrão) |
| `AWS_ACCESS_KEY_ID` | Access key estática opcional | vazio (cadeia padrão AWS) |
| `AWS_SECRET_ACCESS_KEY` | Secret key estática opcional | vazio |
| `AWS_SESSION_TOKEN` | Token opcional para credencial temporária | vazio |
| `S3_PUBLIC_BASE_URL` | Base pública usada no fluxo de avatar | vazio |
| `S3_MAX_BYTES` | Máximo por arquivo em bytes | `5242880` |

Credenciais devem ficar em `.env` local, variáveis de ambiente ou IAM Role. Nunca as inclua em commits, coleções Postman ou capturas. `.env` está ignorado pelo Git; use `.env.example` como modelo.

O cliente configurado precisa de `s3:PutObject`, `s3:GetObject` e `s3:DeleteObject` no bucket/prefixo `arquivos/`. A checagem `HeadObject` usada pelo delete também requer permissão de leitura do objeto. Não habilite leitura pública do bucket para estes endpoints.

### Contratos HTTP

As rotas não exigem um header de autenticação porque o projeto não configura autenticação HTTP no momento. Em produção, proteja a API com o mecanismo de autenticação/autorização do ambiente antes de expor o upload e a exclusão.

#### Upload

- **Método:** `POST`
- **URL:** `/arquivos`
- **Headers:** `Content-Type: multipart/form-data` (deixe o cliente HTTP definir o boundary).
- **Corpo:** campo multipart `arquivo` do tipo arquivo.
- **Sucesso:** `201 Created`, JSON:

```json
{
  "chave": "arquivos/00000000-0000-0000-0000-000000000000",
  "contentType": "text/plain",
  "tamanho": 19
}
```

Exemplo: `curl -F "arquivo=@./amostra.txt" http://localhost:8080/arquivos`.

#### Delete

- **Método:** `DELETE`
- **URL:** `/arquivos/{id}`
- **Headers:** nenhum especial.
- **Parâmetro:** `id` é o UUID devolvido pelo upload (sem o prefixo `arquivos/`).
- **Sucesso:** `204 No Content`.
- **Exemplo:** `curl -X DELETE http://localhost:8080/arquivos/00000000-0000-0000-0000-000000000000`.

#### Download

- **Método:** `GET`
- **URL:** `/arquivos/{id}`
- **Headers:** nenhum especial.
- **Parâmetro:** UUID retornado pelo upload.
- **Sucesso:** `200 OK`, bytes do arquivo, `Content-Type` salvo no S3, `Content-Length`, `Content-Disposition: attachment` e `X-Content-Type-Options: nosniff`.
- **Exemplo:** `curl -OJ http://localhost:8080/arquivos/00000000-0000-0000-0000-000000000000`.

#### Read/visualização

- **Método:** `GET`
- **URL:** `/arquivos/{id}/visualizar`
- **Headers:** nenhum especial.
- **Parâmetro:** UUID retornado pelo upload.
- **Sucesso:** `200 OK` com os bytes e metadados de tipo. PNG, JPEG, GIF, WebP, texto simples e PDF podem ser exibidos inline; outros tipos são enviados como anexo. A resposta inclui `nosniff` e CSP `sandbox`.
- **Exemplo:** `curl -i http://localhost:8080/arquivos/00000000-0000-0000-0000-000000000000/visualizar`.

#### Erros comuns

Erros usam o envelope `timestamp`, `status`, `error` e `message`.

| Status | Situação |
|---|---|
| `400 Bad Request` | multipart inválido, arquivo vazio ou UUID malformado |
| `403 Forbidden` | provedor negou a permissão |
| `404 Not Found` | arquivo não existe no bucket |
| `413 Payload Too Large` | arquivo supera o limite configurado |
| `502 Bad Gateway` | falha de conexão ou erro S3 não classificado |
| `503 Service Unavailable` | `S3_BUCKET` não está configurado |

Exemplo de envelope de erro (formato do contrato):

```json
{
  "timestamp": "2026-12-02T12:00:00Z",
  "status": 404,
  "error": "Not Found",
  "message": "Arquivo nao encontrado."
}
```

### Postman

A coleção `CineStream - Arquivos S3` foi criada no workspace de equipe conectado. O arquivo importável está em [`postman/cinestream-s3.postman_collection.json`](postman/cinestream-s3.postman_collection.json). Configure `baseUrl` (padrão `http://localhost:8080`), selecione um pequeno arquivo sintético na requisição Upload e execute na ordem: Upload, Download, Visualização, Delete e Download ausente. O upload salva `arquivoId` como variável de coleção; as requisições seguintes reutilizam esse UUID.

O workspace remoto e a coleção foram confirmados via Postman MCP. **Não há capturas de respostas reais do Postman nesta entrega:** o Desktop Commander estava offline, o Postman Desktop não estava instalado na sessão, e o controle do navegador foi encerrado pelo mecanismo de segurança por não conseguir confirmar com confiança a URL atual. A coleção contém assertions reproduzíveis, mas sua execução real no Postman ainda precisa ser feita quando o app estiver disponível. Não trate exemplos acima como evidência de uma chamada real.

### Testes automatizados e execução

| Classe | Objetivo e cenários |
|---|---|
| `ArmazenamentoS3ServiceTest` | Mocka `S3Client`; valida argumentos de upload, delete existente/ausente, bytes e MIME de download, permissão negada e falha de conexão. |
| `ArquivoS3ControllerTest` | Valida UUID e resposta de upload, tamanho/configuração, headers/bytes de download, MIME seguro, política de inline/anexo, chave de delete e envelope `404`. |
| `CinestreamApplicationTests` | Smoke test existente: inicializa o contexto Spring e acessa o banco configurado. |

Execute os testes focados com `./mvnw -Dtest=ArmazenamentoS3ServiceTest,ArquivoS3ControllerTest test` (Windows: `mvnw.cmd "-Dtest=ArmazenamentoS3ServiceTest,ArquivoS3ControllerTest" test`). Execute tudo e o empacotamento com `./mvnw verify` (Windows: `mvnw.cmd verify`). Relatórios Surefire são gravados em `target/surefire-reports`.

Resultados efetivamente obtidos em 02/12/2026:

- Testes focados: 16 executados, 0 falhas, 0 erros, 0 ignorados.
- Suíte completa `verify`: 17 executados (7 serviço, 9 controller, 1 contexto), 0 falhas, 0 erros, 0 ignorados; build Maven `SUCCESS`.
- As execuções foram feitas numa cópia temporária do checkout porque o workspace removia o diretório de status do compilador dentro de `target`. A suíte completa conectou ao PostgreSQL local configurado; os testes de S3 usam mocks e não acessaram bucket real.
- Resumo efetivo dos relatórios: [`docs/evidencias/s3-test-report.txt`](docs/evidencias/s3-test-report.txt).
