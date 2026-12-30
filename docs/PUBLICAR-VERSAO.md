# Publicar uma versão

O APK é assinado neste computador, com a pasta `Documents\LavaEmDia-Release`. Nenhuma chave vai para o GitHub.

1. Suba `versionCode` e `versionName` em `android-app/build.gradle.kts`, envie e espere o CI verde nesse commit.
2. Monte do zero, com o commit limpo:

   ```powershell
   $env:LAVA_EM_DIA_RELEASE_DIR = "$env:USERPROFILE\Documents\LavaEmDia-Release"
   ```

   ```powershell
   .\gradlew.bat --no-daemon clean :android-app:assembleRelease
   ```

3. Copie `android-app-release.apk` e `output-metadata.json` de `android-app\build\outputs\apk\release` para uma pasta sem espaço no
   caminho, como `C:\rt\lava\v1.0.1`.
4. Ensaie esse mesmo arquivo: instalar por cima da versão no ar, com dados e ativação, e conferir que nada se perdeu.
5. Crie a Release `v<versão>` com o `android-app-release.apk` ensaiado.
6. Assine e envie o canal (um comando de cada vez):

   ```powershell
   .\scripts\canal-atualizacao.ps1 -Passo assinar -Modo publicar -Versao 1.0.1 -Pasta C:\rt\lava\v1.0.1
   ```

   ```powershell
   .\scripts\canal-atualizacao.ps1 -Passo enviar -Modo publicar -Versao 1.0.1 -Pasta C:\rt\lava\v1.0.1
   ```

7. Confira no ar: o manifesto em `https://raw.githubusercontent.com/BielWeed/lava-em-dia/canal-atualizacao/manifest.json` (demora até
   5 minutos) e o SHA-256 do APK baixado da Release.

A primeira versão não tem canal anterior: o manifesto foi assinado com `atualizacao-manifesto --primeira`.

**Retirar uma versão ruim:** apague a Release dela e use `-Modo retirar` com a versão boa anterior. O canal exige um carimbo mais novo,
então `git revert` no ramo do canal não funciona. Quem já instalou a ruim precisa de uma versão nova, com número maior.

**Manifesto vence em 120 dias:** sem versão nova nesse prazo, use `-Modo reassinar` com a versão que está no ar.
