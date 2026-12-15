# Contrato de la API

`openapi.json` es el contrato real de la API (`/api/v1`), generado por springdoc a partir del código.
`docs/product/07_api_rest.md` es la propuesta inicial y no se actualiza endpoint por endpoint.

- La prueba `OpenApiContractIT` falla si el documento generado deja de coincidir con esta copia.
  Ante un cambio de API intencional, regenerarla y revisar el diff:

  ```bash
  cd backend && KITLISTO_OPENAPI_UPDATE=1 ./mvnw -o verify -Dit.test=OpenApiContractIT -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false
  ```

- La misma prueba exige que toda operación esté bajo `/api/v1`, tenga `summary`, no reciba el tenant desde el
  cliente y, si no es pública a propósito, rechace a un llamador anónimo (401/403).
- En local, el documento vivo está en `http://127.0.0.1:8090/v3/api-docs` (deshabilitado en test y demo).
