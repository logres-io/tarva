package scaffold

import (
	"fmt"
	"path/filepath"
)

func addAuthFiles(files map[string]string, pkg, pkgDir, appTitle, frontend string) {
	files[filepath.Join("src/main/java", pkgDir, "bootstrap", "App.java")] = authAppJava(pkg)
	files[filepath.Join("src/main/java", pkgDir, "routes", "Web.java")] = authWebRoutesJava(pkg, appTitle)
	files[filepath.Join("src/main/java", pkgDir, "models", "User.java")] = authUserModelJava(pkg)
	files[filepath.Join("src/main/java", pkgDir, "database/migrations", "CreateUsersTable.java")] = authCreateUsersMigrationJava(pkg)
	files[filepath.Join("src/main/java", pkgDir, "http/requests", "package-info.java")] = packageInfo(pkg + ".http.requests")
	files[filepath.Join("src/main/java", pkgDir, "http/requests", "LoginRequest.java")] = loginRequestJava(pkg)
	files[filepath.Join("src/main/java", pkgDir, "http/requests", "RegisterRequest.java")] = registerRequestJava(pkg)
	files[filepath.Join("src/main/java", pkgDir, "handlers", "AuthHandlers.java")] = authHandlersJava(pkg)
	files[filepath.Join("src/test/java", pkgDir, "AppTest.java")] = authAppTestJava(pkg)

	for rel, content := range authFrontendFiles(frontend) {
		files[filepath.FromSlash(rel)] = content
	}
}

func authAppJava(pkg string) string {
	return fmt.Sprintf(`package %s.bootstrap;

import %s.models.User;
import %s.routes.Api;
import %s.routes.Web;
import %s.services.Services;
import dev.seroni.auth.Auth;
import dev.seroni.auth.AuthSession;
import dev.seroni.auth.Authenticate;
import dev.seroni.auth.RedirectIfAuthenticated;
import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.database.Database;
import dev.seroni.database.auth.ModelUserProvider;
import dev.seroni.foundation.Application;
import dev.seroni.foundation.ApplicationBuilder;
import dev.seroni.hash.Hasher;
import dev.seroni.http.vertx.VertxHttpServer;
import dev.seroni.inertia.InertiaMiddleware;
import dev.seroni.session.SessionManager;
import dev.seroni.view.ViewRegistry;
import dev.seroni.views.jte.JteViews;
import java.nio.file.Path;
import java.util.Map;

/// Configures and boots the application with session auth and Inertia.
public final class App {

  private App() {}

  public static Application create(Env env) {
    return configure(env).build();
  }

  public static ApplicationBuilder configure(Env env) {
    return Application.configure(env)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(Hasher.KEY, Hasher::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(Database.KEY, Database::boot)
        .withServices(ViewRegistry.KEY, JteViews.directory(Path.of("resources/views")))
        .withServices(Services.KEY, Services::boot)
        .withMiddleware(m -> m.webDefaults()
            .alias("auth.session", AuthSession.of(ModelUserProvider.of(User.class)))
            .alias("auth", Authenticate.INSTANCE)
            .alias("guest", RedirectIfAuthenticated.INSTANCE)
            .alias("inertia", InertiaMiddleware.builder()
                .errorPage("Error")
                .share(request -> {
                  User user = Auth.user(User.class);
                  return user == null
                      ? Map.of("auth", Map.of())
                      : Map.of("auth", Map.of("user", Map.of(
                          "id", user.id(), "name", user.name(), "email", user.email())));
                })
                .build())
            .appendToGroup("web", "auth.session")
            .appendToGroup("web", "inertia"))
        .withRouting(Web::routes)
        .withRouting(Api::routes)
        .withServer(VertxHttpServer.factory());
  }
}
`, pkg, pkg, pkg, pkg, pkg)
}

func authWebRoutesJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s.routes;

import %s.handlers.AuthHandlers;
import %s.handlers.Home;
import dev.seroni.http.HttpException;
import dev.seroni.routing.Router;

/// Browser routes for %s.
public final class Web {

  private Web() {}

  public static void routes(Router router) {
    router.middleware("web").group(web -> {
      web.get("/", Home::index).name("home");

      web.middleware("guest").group(guest -> {
        guest.get("/login", AuthHandlers::showLogin).name("login");
        guest.post("/login", AuthHandlers::login).name("login.store");
        guest.get("/register", AuthHandlers::showRegister).name("register");
        guest.post("/register", AuthHandlers::register).name("register.store");
        guest.get("/forgot-password", AuthHandlers::showForgotPassword).name("password.request");
        guest.post("/forgot-password", AuthHandlers::sendResetLink).name("password.email");
        guest.get("/reset-password/{token}", AuthHandlers::showResetPassword).name("password.reset");
        guest.post("/reset-password", AuthHandlers::resetPassword).name("password.update");
      });

      web.middleware("auth").group(authed -> {
        authed.get("/dashboard", AuthHandlers::dashboard).name("dashboard");
        authed.post("/logout", AuthHandlers::logout).name("logout");
      });

      web.fallback(request -> {
        throw HttpException.notFound();
      });
    });
  }
}
`, pkg, pkg, pkg, appTitle)
}

func authUserModelJava(pkg string) string {
	return fmt.Sprintf(`package %s.models;

import dev.seroni.auth.Authenticatable;
import dev.seroni.database.model.Model;
import dev.seroni.hash.PasswordHash;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/// Registered user with session authentication support.
@Model
public record User(
    long id,
    String name,
    String email,
    PasswordHash password,
    @Nullable String rememberToken,
    Instant createdAt,
    Instant updatedAt) implements Authenticatable {

  @Override
  public String authIdentifier() {
    return Long.toString(id);
  }

  @Override
  public String authPassword() {
    return password.value();
  }

  @Override
  public @Nullable String authRememberToken() {
    return rememberToken;
  }
}
`, pkg)
}

func authCreateUsersMigrationJava(pkg string) string {
	return fmt.Sprintf(`package %s.database.migrations;

import dev.seroni.database.schema.Schema;

/// Creates the users table with password and remember_token columns.
public final class CreateUsersTable {

  private CreateUsersTable() {}

  public static void run() {
    Schema.create("users", table -> {
      table.id();
      table.string("name");
      table.string("email").unique();
      table.string("password");
      table.string("remember_token").nullable();
      table.timestamps();
    });
  }
}
`, pkg)
}

func loginRequestJava(pkg string) string {
	return fmt.Sprintf(`package %s.http.requests;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.required;

import dev.seroni.validation.Authorization;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rule;
import dev.seroni.validation.Rules;
import org.jspecify.annotations.Nullable;

/// Validated input for POST /login.
@Input
public record LoginRequest(
    String email,
    String password,
    @Nullable Boolean remember) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(LoginRequest_.EMAIL, required(), Rule.email()),
        field(LoginRequest_.PASSWORD, required()));
  }
}
`, pkg)
}

func registerRequestJava(pkg string) string {
	return fmt.Sprintf(`package %s.http.requests;

import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.max;
import static dev.seroni.validation.Rule.min;
import static dev.seroni.validation.Rule.required;

import %s.models.User;
import dev.seroni.database.validation.ModelRules;
import dev.seroni.validation.Authorization;
import dev.seroni.validation.FormRequest;
import dev.seroni.validation.Input;
import dev.seroni.validation.Rule;
import dev.seroni.validation.Rules;

/// Validated input for POST /register.
@Input
public record RegisterRequest(
    String name,
    String email,
    String password) implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(RegisterRequest_.NAME, required(), max(255)),
        field(RegisterRequest_.EMAIL, required(), Rule.email(), ModelRules.unique(User.class)),
        field(RegisterRequest_.PASSWORD, required(), min(8)));
  }
}
`, pkg, pkg)
}

func authHandlersJava(pkg string) string {
	return fmt.Sprintf(`package %s.handlers;

import %s.http.requests.LoginRequest;
import %s.http.requests.RegisterRequest;
import %s.models.User;
import dev.seroni.auth.Auth;
import dev.seroni.database.Values;
import dev.seroni.database.model.Models;
import dev.seroni.foundation.Redirect;
import dev.seroni.hash.Hash;
import dev.seroni.head.Head;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.inertia.Inertia;
import java.util.Locale;
import java.util.Map;

/// Starter authentication handlers for login, registration, password reset, and dashboard.
public final class AuthHandlers {

  private AuthHandlers() {}

  public static Response showLogin(Request request) {
    Head.setTitle("Log in");
    return Inertia.render("auth/Login");
  }

  public static Response login(Request request) {
    LoginRequest input = request.validate(LoginRequest.class);
    Auth.attempt(
        input.email().trim().toLowerCase(Locale.ROOT),
        input.password(),
        Boolean.TRUE.equals(input.remember()));
    return Auth.redirectIntended("/dashboard");
  }

  public static Response showRegister(Request request) {
    Head.setTitle("Register");
    return Inertia.render("auth/Register");
  }

  public static Response register(Request request) {
    RegisterRequest input = request.validate(RegisterRequest.class);
    User user = Models.create(User.class, Values.of(
        "name", input.name().trim(),
        "email", input.email().trim().toLowerCase(Locale.ROOT),
        "password", Hash.make(input.password())));
    Auth.login(user, false);
    return Redirect.route("dashboard");
  }

  public static Response showForgotPassword(Request request) {
    Head.setTitle("Forgot password");
    return Inertia.render("auth/ForgotPassword");
  }

  public static Response sendResetLink(Request request) {
    return Redirect.route("password.request")
        .with("status", "If an account exists for that email, a reset link has been sent.");
  }

  public static Response showResetPassword(Request request) {
    Head.setTitle("Reset password");
    return Inertia.render("auth/ResetPassword",
        "token", request.param("token"),
        "email", request.query("email") == null ? "" : request.query("email"));
  }

  public static Response resetPassword(Request request) {
    return Redirect.route("login").with("status", "Your password has been reset.");
  }

  public static Response dashboard(Request request) {
    Head.setTitle("Dashboard");
    User user = Auth.requireUser(User.class);
    return Inertia.render("Dashboard",
        "user", Map.of("id", user.id(), "name", user.name(), "email", user.email()));
  }

  public static Response logout(Request request) {
    Auth.logout();
    return Redirect.route("home");
  }
}
`, pkg, pkg, pkg, pkg)
}

func authAppTestJava(pkg string) string {
	return fmt.Sprintf(`package %s;

import %s.bootstrap.App;
import %s.database.migrations.Migrations;
import dev.seroni.config.Env;
import dev.seroni.crypt.Encrypter;
import dev.seroni.database.Database;
import dev.seroni.database.migrations.Migrator;
import dev.seroni.foundation.Application;
import dev.seroni.testing.TestClient;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AppTest {

  @TempDir
  Path tempDir;

  private Application app() {
    return App.create(Env.of(Map.of(
        "APP_ENV", "testing",
        "APP_NAME", "Test App",
        "APP_KEY", Encrypter.generateKey(),
        "DATABASE_URL", "sqlite://" + tempDir.resolve("test.sqlite").toAbsolutePath())));
  }

  @Test
  void theHomePageIsTheWelcomeComponentWithItsProps() {
    try (Application app = app()) {
      TestClient.of(app).get("/").assertOk()
          .assertInertia("Welcome")
          .assertProp("appName", "Test App")
          .assertProp("javaVersion", Runtime.version().feature());
    }
  }

  @Test
  void authPagesRenderAndDashboardRequiresAuthentication() throws Exception {
    try (Application app = app()) {
      app.call(() -> new Migrator(Database.KEY.get(), Migrations.ALL).migrate());
      TestClient client = TestClient.of(app);
      client.get("/login").assertOk().assertInertia("auth/Login");
      client.get("/register").assertOk().assertInertia("auth/Register");
      client.get("/forgot-password").assertOk().assertInertia("auth/ForgotPassword");
      client.get("/dashboard").assertRedirect("/login");

      client.postForm("/register", Map.of(
          "name", "Ada Lovelace",
          "email", "ada@example.com",
          "password", "supersecret"))
          .assertRedirect("/dashboard");

      client.get("/dashboard").assertOk()
          .assertInertia("Dashboard")
          .assertProp("user.email", "ada@example.com");
    }
  }

  @Test
  void anUnknownPageIsTheErrorComponentAndTheApiAnswersJson() {
    try (Application app = app()) {
      TestClient client = TestClient.of(app);
      client.get("/nowhere").assertNotFound().assertInertia("Error").assertProp("error.status", 404);
      client.getJson("/api/health").assertOk().assertJsonPath("status", "ok");
    }
  }
}
`, pkg, pkg, pkg)
}

func authFrontendFiles(frontend string) map[string]string {
	switch frontend {
	case "vue":
		return map[string]string{
			"resources/js/pages/auth/Login.vue":          vueLoginPage(),
			"resources/js/pages/auth/Register.vue":       vueRegisterPage(),
			"resources/js/pages/auth/ForgotPassword.vue": vueForgotPasswordPage(),
			"resources/js/pages/auth/ResetPassword.vue":  vueResetPasswordPage(),
			"resources/js/pages/Dashboard.vue":           vueDashboardPage(),
		}
	case "svelte":
		return map[string]string{
			"resources/js/pages/auth/Login.svelte":          svelteLoginPage(),
			"resources/js/pages/auth/Register.svelte":       svelteRegisterPage(),
			"resources/js/pages/auth/ForgotPassword.svelte": svelteForgotPasswordPage(),
			"resources/js/pages/auth/ResetPassword.svelte":  svelteResetPasswordPage(),
			"resources/js/pages/Dashboard.svelte":           svelteDashboardPage(),
		}
	default:
		return map[string]string{
			"resources/js/pages/auth/Login.tsx":          reactLoginPage(),
			"resources/js/pages/auth/Register.tsx":       reactRegisterPage(),
			"resources/js/pages/auth/ForgotPassword.tsx": reactForgotPasswordPage(),
			"resources/js/pages/auth/ResetPassword.tsx":  reactResetPasswordPage(),
			"resources/js/pages/Dashboard.tsx":           reactDashboardPage(),
		}
	}
}

func reactLoginPage() string {
	return `import { Link, useForm } from '@inertiajs/react';
import type { FormEvent } from 'react';

export default function Login() {
    const form = useForm({ email: '', password: '', remember: false });

    function submit(e: FormEvent) {
        e.preventDefault();
        form.post('/login');
    }

    return (
        <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Log in</h1>
            <form onSubmit={submit} className="mt-6 space-y-4">
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="email">Email</label>
                    <input
                        id="email"
                        type="email"
                        required
                        value={form.data.email}
                        onChange={(e) => form.setData('email', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                    {form.errors.email && <p className="mt-1 text-sm text-red-600">{form.errors.email}</p>}
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="password">Password</label>
                    <input
                        id="password"
                        type="password"
                        required
                        value={form.data.password}
                        onChange={(e) => form.setData('password', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <label className="flex items-center gap-2 text-sm text-slate-600">
                    <input
                        type="checkbox"
                        checked={form.data.remember}
                        onChange={(e) => form.setData('remember', e.target.checked)}
                    />
                    Remember me
                </label>
                <button
                    type="submit"
                    disabled={form.processing}
                    className="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 disabled:opacity-50"
                >
                    Log in
                </button>
            </form>
            <div className="mt-6 flex justify-between text-sm text-slate-600">
                <Link href="/forgot-password" className="underline">Forgot password?</Link>
                <Link href="/register" className="underline">Create an account</Link>
            </div>
        </main>
    );
}
`
}

func reactRegisterPage() string {
	return `import { Link, useForm } from '@inertiajs/react';
import type { FormEvent } from 'react';

export default function Register() {
    const form = useForm({ name: '', email: '', password: '', password_confirmation: '' });

    function submit(e: FormEvent) {
        e.preventDefault();
        form.post('/register');
    }

    return (
        <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Create an account</h1>
            <form onSubmit={submit} className="mt-6 space-y-4">
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="name">Name</label>
                    <input
                        id="name"
                        type="text"
                        required
                        value={form.data.name}
                        onChange={(e) => form.setData('name', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="email">Email</label>
                    <input
                        id="email"
                        type="email"
                        required
                        value={form.data.email}
                        onChange={(e) => form.setData('email', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                    {form.errors.email && <p className="mt-1 text-sm text-red-600">{form.errors.email}</p>}
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="password">Password</label>
                    <input
                        id="password"
                        type="password"
                        required
                        value={form.data.password}
                        onChange={(e) => form.setData('password', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <button
                    type="submit"
                    disabled={form.processing}
                    className="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 disabled:opacity-50"
                >
                    Register
                </button>
            </form>
            <p className="mt-6 text-center text-sm text-slate-600">
                Already registered? <Link href="/login" className="underline">Log in</Link>
            </p>
        </main>
    );
}
`
}

func reactForgotPasswordPage() string {
	return `import { Link, useForm } from '@inertiajs/react';
import type { FormEvent } from 'react';

export default function ForgotPassword() {
    const form = useForm({ email: '' });

    function submit(e: FormEvent) {
        e.preventDefault();
        form.post('/forgot-password');
    }

    return (
        <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Reset your password</h1>
            <form onSubmit={submit} className="mt-6 space-y-4">
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="email">Email</label>
                    <input
                        id="email"
                        type="email"
                        required
                        value={form.data.email}
                        onChange={(e) => form.setData('email', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <button
                    type="submit"
                    disabled={form.processing}
                    className="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800"
                >
                    Send password reset link
                </button>
            </form>
            <p className="mt-6 text-center text-sm text-slate-600">
                <Link href="/login" className="underline">Back to log in</Link>
            </p>
        </main>
    );
}
`
}

func reactResetPasswordPage() string {
	return `import { useForm } from '@inertiajs/react';
import type { FormEvent } from 'react';

interface Props {
    token: string;
    email: string;
}

export default function ResetPassword({ token, email }: Props) {
    const form = useForm({ token, email, password: '', password_confirmation: '' });

    function submit(e: FormEvent) {
        e.preventDefault();
        form.post('/reset-password');
    }

    return (
        <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Choose a new password</h1>
            <form onSubmit={submit} className="mt-6 space-y-4">
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="email">Email</label>
                    <input
                        id="email"
                        type="email"
                        required
                        value={form.data.email}
                        onChange={(e) => form.setData('email', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-700" htmlFor="password">New password</label>
                    <input
                        id="password"
                        type="password"
                        required
                        value={form.data.password}
                        onChange={(e) => form.setData('password', e.target.value)}
                        className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm"
                    />
                </div>
                <button
                    type="submit"
                    disabled={form.processing}
                    className="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800"
                >
                    Reset password
                </button>
            </form>
        </main>
    );
}
`
}

func reactDashboardPage() string {
	return `import { router } from '@inertiajs/react';

interface Props {
    user: { id: number; name: string; email: string };
}

export default function Dashboard({ user }: Props) {
    return (
        <main className="mx-auto max-w-3xl px-6 py-12">
            <div className="flex items-center justify-between">
                <div>
                    <h1 className="text-2xl font-semibold text-slate-900">Dashboard</h1>
                    <p className="mt-1 text-sm text-slate-600">Signed in as {user.name} ({user.email})</p>
                </div>
                <button
                    type="button"
                    onClick={() => router.post('/logout')}
                    className="rounded-md border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50"
                >
                    Log out
                </button>
            </div>
        </main>
    );
}
`
}

func vueLoginPage() string {
	return `<script setup lang="ts">
import { Link, useForm } from '@inertiajs/vue3';

const form = useForm({ email: '', password: '', remember: false });
const submit = () => form.post('/login');
</script>

<template>
    <main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
        <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Log in</h1>
        <form @submit.prevent="submit" class="mt-6 space-y-4">
            <div>
                <label class="block text-sm font-medium text-slate-700" for="email">Email</label>
                <input id="email" v-model="form.email" type="email" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
                <p v-if="form.errors.email" class="mt-1 text-sm text-red-600">{{ form.errors.email }}</p>
            </div>
            <div>
                <label class="block text-sm font-medium text-slate-700" for="password">Password</label>
                <input id="password" v-model="form.password" type="password" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            </div>
            <label class="flex items-center gap-2 text-sm text-slate-600">
                <input v-model="form.remember" type="checkbox" /> Remember me
            </label>
            <button type="submit" :disabled="form.processing" class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Log in</button>
        </form>
        <div class="mt-6 flex justify-between text-sm text-slate-600">
            <Link href="/forgot-password" class="underline">Forgot password?</Link>
            <Link href="/register" class="underline">Create an account</Link>
        </div>
    </main>
</template>
`
}

func vueRegisterPage() string {
	return `<script setup lang="ts">
import { Link, useForm } from '@inertiajs/vue3';

const form = useForm({ name: '', email: '', password: '' });
const submit = () => form.post('/register');
</script>

<template>
    <main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
        <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Create an account</h1>
        <form @submit.prevent="submit" class="mt-6 space-y-4">
            <div>
                <label class="block text-sm font-medium text-slate-700" for="name">Name</label>
                <input id="name" v-model="form.name" type="text" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            </div>
            <div>
                <label class="block text-sm font-medium text-slate-700" for="email">Email</label>
                <input id="email" v-model="form.email" type="email" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
                <p v-if="form.errors.email" class="mt-1 text-sm text-red-600">{{ form.errors.email }}</p>
            </div>
            <div>
                <label class="block text-sm font-medium text-slate-700" for="password">Password</label>
                <input id="password" v-model="form.password" type="password" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            </div>
            <button type="submit" :disabled="form.processing" class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Register</button>
        </form>
        <p class="mt-6 text-center text-sm text-slate-600">Already registered? <Link href="/login" class="underline">Log in</Link></p>
    </main>
</template>
`
}

func vueForgotPasswordPage() string {
	return `<script setup lang="ts">
import { Link, useForm } from '@inertiajs/vue3';

const form = useForm({ email: '' });
const submit = () => form.post('/forgot-password');
</script>

<template>
    <main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
        <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Reset your password</h1>
        <form @submit.prevent="submit" class="mt-6 space-y-4">
            <div>
                <label class="block text-sm font-medium text-slate-700" for="email">Email</label>
                <input id="email" v-model="form.email" type="email" required class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            </div>
            <button type="submit" :disabled="form.processing" class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Send password reset link</button>
        </form>
        <p class="mt-6 text-center text-sm text-slate-600"><Link href="/login" class="underline">Back to log in</Link></p>
    </main>
</template>
`
}

func vueResetPasswordPage() string {
	return `<script setup lang="ts">
import { useForm } from '@inertiajs/vue3';

const props = defineProps<{ token: string; email: string }>();
const form = useForm({ token: props.token, email: props.email, password: '' });
const submit = () => form.post('/reset-password');
</script>

<template>
    <main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
        <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Choose a new password</h1>
        <form @submit.prevent="submit" class="mt-6 space-y-4">
            <input v-model="form.email" type="email" required class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            <input v-model="form.password" type="password" required placeholder="New password" class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            <button type="submit" :disabled="form.processing" class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Reset password</button>
        </form>
    </main>
</template>
`
}

func vueDashboardPage() string {
	return `<script setup lang="ts">
import { router } from '@inertiajs/vue3';

defineProps<{ user: { id: number; name: string; email: string } }>();
const logout = () => router.post('/logout');
</script>

<template>
    <main class="mx-auto max-w-3xl px-6 py-12">
        <div class="flex items-center justify-between">
            <div>
                <h1 class="text-2xl font-semibold text-slate-900">Dashboard</h1>
                <p class="mt-1 text-sm text-slate-600">Signed in as {{ user.name }} ({{ user.email }})</p>
            </div>
            <button type="button" @click="logout" class="rounded-md border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700">Log out</button>
        </div>
    </main>
</template>
`
}

func svelteLoginPage() string {
	return `<script lang="ts">
    import { Link, useForm } from '@inertiajs/svelte';

    const form = useForm({ email: '', password: '', remember: false });
    function submit(e: SubmitEvent) {
        e.preventDefault();
        $form.post('/login');
    }
</script>

<main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
    <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Log in</h1>
    <form onsubmit={submit} class="mt-6 space-y-4">
        <div>
            <label class="block text-sm font-medium text-slate-700" for="email">Email</label>
            <input id="email" type="email" required bind:value={$form.email} class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
            {#if $form.errors.email}<p class="mt-1 text-sm text-red-600">{$form.errors.email}</p>{/if}
        </div>
        <div>
            <label class="block text-sm font-medium text-slate-700" for="password">Password</label>
            <input id="password" type="password" required bind:value={$form.password} class="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        </div>
        <button type="submit" disabled={$form.processing} class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Log in</button>
    </form>
    <div class="mt-6 flex justify-between text-sm text-slate-600">
        <Link href="/forgot-password" class="underline">Forgot password?</Link>
        <Link href="/register" class="underline">Create an account</Link>
    </div>
</main>
`
}

func svelteRegisterPage() string {
	return `<script lang="ts">
    import { Link, useForm } from '@inertiajs/svelte';

    const form = useForm({ name: '', email: '', password: '' });
    function submit(e: SubmitEvent) {
        e.preventDefault();
        $form.post('/register');
    }
</script>

<main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
    <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Create an account</h1>
    <form onsubmit={submit} class="mt-6 space-y-4">
        <input type="text" required placeholder="Name" bind:value={$form.name} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <input type="email" required placeholder="Email" bind:value={$form.email} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <input type="password" required placeholder="Password" bind:value={$form.password} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <button type="submit" disabled={$form.processing} class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Register</button>
    </form>
    <p class="mt-6 text-center text-sm text-slate-600">Already registered? <Link href="/login" class="underline">Log in</Link></p>
</main>
`
}

func svelteForgotPasswordPage() string {
	return `<script lang="ts">
    import { Link, useForm } from '@inertiajs/svelte';

    const form = useForm({ email: '' });
    function submit(e: SubmitEvent) {
        e.preventDefault();
        $form.post('/forgot-password');
    }
</script>

<main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
    <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Reset your password</h1>
    <form onsubmit={submit} class="mt-6 space-y-4">
        <input type="email" required placeholder="Email" bind:value={$form.email} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <button type="submit" disabled={$form.processing} class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Send password reset link</button>
    </form>
    <p class="mt-6 text-center text-sm text-slate-600"><Link href="/login" class="underline">Back to log in</Link></p>
</main>
`
}

func svelteResetPasswordPage() string {
	return `<script lang="ts">
    import { useForm } from '@inertiajs/svelte';

    let { token, email }: { token: string; email: string } = $props();
    const form = useForm({ token, email, password: '' });
    function submit(e: SubmitEvent) {
        e.preventDefault();
        $form.post('/reset-password');
    }
</script>

<main class="mx-auto flex min-h-screen max-w-md flex-col justify-center px-6 py-12">
    <h1 class="text-2xl font-semibold tracking-tight text-slate-900">Choose a new password</h1>
    <form onsubmit={submit} class="mt-6 space-y-4">
        <input type="email" required bind:value={$form.email} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <input type="password" required placeholder="New password" bind:value={$form.password} class="w-full rounded-md border border-slate-300 px-3 py-2 text-sm" />
        <button type="submit" disabled={$form.processing} class="w-full rounded-md bg-slate-900 px-4 py-2 text-sm font-medium text-white">Reset password</button>
    </form>
</main>
`
}

func svelteDashboardPage() string {
	return `<script lang="ts">
    import { router } from '@inertiajs/svelte';

    let { user }: { user: { id: number; name: string; email: string } } = $props();
</script>

<main class="mx-auto max-w-3xl px-6 py-12">
    <div class="flex items-center justify-between">
        <div>
            <h1 class="text-2xl font-semibold text-slate-900">Dashboard</h1>
            <p class="mt-1 text-sm text-slate-600">Signed in as {user.name} ({user.email})</p>
        </div>
        <button type="button" onclick={() => router.post('/logout')} class="rounded-md border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700">Log out</button>
    </div>
</main>
`
}
