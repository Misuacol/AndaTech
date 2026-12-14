# Subir AndaTech a GitHub

> Haced el repositorio **PRIVADO**. Lleva `google-services.json`, el token de cliente de Facebook,
> el keystore de depuración compartido (su huella está registrada en Firebase y en Meta) y el código
> de vinculación del andador01. Sin estos archivos la app no compila o no deja entrar con Google o
> Facebook, así que deben estar en el repositorio, pero no a la vista de cualquiera.
>
> **Nunca** subáis `credenciales.json` ni el `...firebase-adminsdk-....json` (clave privada de
> Firebase de la Raspberry). El `.gitignore` ya los excluye.

## Opción A · GitHub Desktop (sin comandos)
1. Descomprimid `AndaTech_App.zip` en una carpeta (por ejemplo `Documentos\AndaTech_App`).
2. GitHub Desktop → **File → Add local repository** → elegid la carpeta `AndaTech_App` →
   «create a repository» → **Create repository**.
3. Revisad la lista de cambios: **no** debe aparecer `credenciales.json` ni ningún `adminsdk`.
4. Escribid un mensaje (p. ej. «AndaTech: app, pasarela Raspberry y firmware») → **Commit to main**.
5. **Publish repository** → marcad **Keep this code private** → Publish.
6. GitHub web → el repositorio → **Settings → Collaborators → Add people** para añadir al grupo.

## Opción B · Terminal
```bash
cd AndaTech_App
git init -b main
git add .
git status            # comprobad que NO sale credenciales.json ni adminsdk
git commit -m "AndaTech: app, pasarela Raspberry y firmware"
git remote add origin https://github.com/<usuario>/AndaTech.git   # repo PRIVADO vacío creado antes en GitHub
git push -u origin main
```

## Después de clonar
- Android Studio → **Open** → carpeta del proyecto → esperar al *Gradle Sync* → ▶ Run.
  (`local.properties` lo crea Android Studio solo.)
- Raspberry: copiad vuestro `credenciales.json` a `raspberry_pi/` y usad `ENVIAR_A_LA_RASPBERRY.bat`.
  `instalar.sh` crea `config.ini` a partir de `config.ini.example` (ya preparado para andador01).
