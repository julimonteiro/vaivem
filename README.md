# Vaivém

Manda arquivos, fotos, texto e links entre um celular Android e um Mac, nos dois sentidos.

- `server/`: servidor em Go (só biblioteca padrão), com a porta pública e o controle local.
- `mac/`: app de barra de menus, que leva o servidor dentro.
- `android/`: app com "Compartilhar → Vaivém" e recebimento em segundo plano.

## Como usar

O servidor escuta em `192.168.64.1:8788` (rede do Docker, mude com `-public`) e precisa de um
proxy com HTTPS na frente. No Caddy:

```
vaivem.example.com {
    reverse_proxy host.docker.internal:8788
}
```

Mac: `mac/build.sh` gera `mac/build/Vaivém.app` (bastam Go e as Command Line Tools).

Android: opcionalmente ponha `vaivem.url=https://vaivem.example.com` em `android/local.properties`
e rode `cd android && ./gradlew assembleRelease`. O APK é assinado com a chave de depuração local.

Para parear, escolha "Parear celular…" no Mac e digite o código no app.

Testes: `cd server && go test ./...` e `cd android && ./gradlew testDebugUnitTest`.
