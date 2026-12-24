import { api, Problem } from './api.js';

const main = document.getElementById('main');
const nav = document.getElementById('nav');
const status = document.getElementById('status');

let me; // undefined: not asked yet, null: signed out

// --- Building blocks ---

/** Creates an element. Text goes in as text nodes, so nothing from the API is ever parsed as HTML. */
function h(tag, attributes = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    else if (value === true) element.setAttribute(name, '');
    else if (value !== false && value !== undefined) element.setAttribute(name, value);
  }
  element.append(...children.flat().filter((child) => child !== undefined));
  return element;
}

const link = (href, text) => h('a', { href }, text);
const p = (...children) => h('p', {}, ...children);
const when = (instant) => new Date(instant).toLocaleString();

function say(message) {
  status.textContent = message;
}

/** A button that runs an API call and shows its problem, if any, in the status line. */
function action(text, run, attributes = {}) {
  const button = h('button', { type: 'button', class: 'plain', ...attributes, onclick: async () => {
    button.disabled = true;
    try {
      await run();
    } catch (problem) {
      failed(problem, say);
    } finally {
      button.disabled = false;
    }
  } }, text);
  return button;
}

/**
 * A form. Each field is `{ name, label, hint, type, ... }`, and the rest become attributes of the input. Field errors
 * of a problem are shown next to their input, everything else above the button.
 */
function form(submitText, fields, submit) {
  const alert = h('p', { class: 'error', role: 'alert' });
  const inputs = {};
  const errors = {};
  const prefix = `f${++formCount}-`;
  const rows = fields.map(({ name, label, hint, value, tag = 'input', type = 'text', ...attributes }) => {
    const id = prefix + name;
    const checkbox = type === 'checkbox';
    const input = h(tag, {
      id, name, type: tag === 'input' ? type : undefined, required: !checkbox, ...attributes,
      'aria-describedby': `${hint ? `${id}-hint ` : ''}${id}-error`,
    });
    if (checkbox) input.checked = value ?? false;
    else input.value = value ?? '';
    inputs[name] = input;
    errors[name] = h('p', { id: `${id}-error`, class: 'error' });
    const text = h('label', { for: id }, label);
    return h('div', { class: 'field' },
      checkbox ? h('div', { class: 'row' }, input, text) : [text, input],
      hint ? h('p', { id: `${id}-hint`, class: 'hint' }, hint) : undefined,
      errors[name]);
  });
  const button = h('button', { type: 'submit' }, submitText);

  return h('form', { onsubmit: async (event) => {
    event.preventDefault();
    say('');
    alert.textContent = '';
    for (const name in inputs) {
      inputs[name].removeAttribute('aria-invalid');
      errors[name].textContent = '';
    }
    button.disabled = true;
    try {
      await submit(Object.fromEntries(Object.entries(inputs).map(
        ([name, input]) => [name, input.type === 'checkbox' ? input.checked : input.value])));
    } catch (problem) {
      failed(problem, (message) => {
        const other = [];
        for (const { field, message: text } of problem.errors ?? []) {
          if (!inputs[field]) {
            other.push(`${field} ${text}`.trim());
            continue;
          }
          errors[field].textContent += `${text} `;
          inputs[field].setAttribute('aria-invalid', 'true');
        }
        alert.textContent = [message, ...other].join(' ');
        Object.values(inputs).find((input) => input.ariaInvalid === 'true')?.focus();
      });
    } finally {
      button.disabled = false;
    }
  } }, rows, alert, button);
}
let formCount = 0;

/** Shows a problem, or the login form when the session has ended. */
function failed(problem, show) {
  if (!(problem instanceof Problem)) {
    console.error(problem);
    show('Something went wrong. Reload the page.');
  } else if (problem.type === 'unauthenticated' && me) {
    me = null;
    route().then(() => say('Your session has ended. Log in again.'));
  } else {
    show(problem.message);
  }
}

// --- Pages: each returns a heading followed by its content ---

const email = { name: 'email', label: 'Email address', type: 'email', autocomplete: 'email' };
const newPassword = {
  label: 'New password', type: 'password', autocomplete: 'new-password', maxlength: 128, hint: 'At least 15 characters.',
};

function login() {
  const steps = h('div');
  const done = async () => {
    me = undefined;
    // Stays on the page the user asked for, e.g. /settings/emails from an email.
    if (location.pathname === '/login') go('/');
    else await route();
  };
  steps.append(form('Log in', [
    { name: 'identifier', label: 'Username or email address', autocomplete: 'username' },
    { name: 'password', label: 'Password', type: 'password', autocomplete: 'current-password' },
    { name: 'rememberMe', label: 'Keep me logged in', type: 'checkbox' },
  ], async (credentials) => {
    const { status: code, data } = await api('POST', '/auth/login', credentials);
    if (code !== 202) return done();
    // 202: the password was right, and the account has two-factor authentication.
    steps.replaceChildren(form('Continue', [{
      name: 'code', label: 'Authentication code', autocomplete: 'one-time-code',
      hint: 'The 6 digits from your authenticator app, or a recovery code.',
    }], async ({ code }) => {
      try {
        await api('POST', '/auth/login/mfa', { mfaToken: data.mfaToken, code });
      } catch (problem) {
        if (problem.type !== 'mfa-challenge-expired') throw problem;
        await route();
        return say('That took too long. Log in again.');
      }
      await done();
    }));
    steps.querySelector('input').focus();
  }), p(link('/forgot-password', 'Forgot your password?'), ' · ', link('/verify-email', 'Resend the confirmation email')));
  return ['Log in', steps, p('No account yet? ', link('/sign-up', 'Sign up'))];
}

function signUp(token) {
  if (!token) {
    return ['Sign up', form('Send me a link', [email], async (body) => {
      await api('POST', '/auth/register', body);
      // The same answer for a known address, so this page never reveals who has an account.
      show('Check your inbox', p(`We sent a message to ${body.email}. Open the link in it to continue.`),
        p('Running locally? Every email is in ', link('http://localhost:8025', 'Mailpit'), '.'));
    })];
  }
  return ['Choose a username and password', form('Create account', [
    { name: 'username', label: 'Username', autocomplete: 'username', hint: '3 to 32 letters, digits, dots, dashes or underscores.' },
    { ...newPassword, name: 'password', label: 'Password' },
  ], async (body) => {
    await api('POST', '/auth/register/complete', { token, ...body });
    go('/login');
    say('Your account is ready. Log in to start.');
  }), p('Link already used? ', link('/login', 'Log in'), ' or ', link('/forgot-password', 'reset your password'), '.')];
}

function verifyEmail(token) {
  // Confirming takes a click: mail scanners open links.
  return ['Confirm your email address',
    ...(token ? [form('Confirm this address', [], async () => {
      await api('POST', '/auth/verify-email', { token });
      me = undefined;
      go('/');
      say('Your email address is confirmed.');
    }), h('h2', {}, 'Need a new link?')] : []),
    form('Send a new link', [email], async (body) => {
      await api('POST', '/auth/verify-email/resend', body);
      say('If that address is waiting to be confirmed, a new link is on its way.');
    })];
}

function forgotPassword() {
  return ['Reset your password', form('Send me a link', [email], async (body) => {
    await api('POST', '/auth/password-reset', body);
    show('Check your inbox', p(`If ${body.email} has an account, a link to choose a new password is on its way.`));
  })];
}

function resetPassword(token) {
  if (!token) return forgotPassword();
  return ['Choose a new password', form('Save password', [{ ...newPassword, name: 'newPassword' }], async (body) => {
    await api('POST', '/auth/password-reset/confirm', { token, ...body });
    me = null; // a reset ends every session
    go('/login');
    say('Your password is changed. Log in with the new one.');
  }), p('Link expired? ', link('/forgot-password', 'Get a new one'))];
}

async function unsubscribe(token) {
  if (!token) return ['Unsubscribe', p('This link is incomplete. Open the one in the email again, or ', link('/settings/emails', 'change your email settings'), '.')];
  const query = `?token=${encodeURIComponent(token)}`;
  const { data } = await api('GET', `/mail/unsubscribe${query}`);
  const stop = (path, message) => async () => {
    await api('POST', path + query);
    show('You are unsubscribed', p(message), p(link('/settings/emails', 'Email settings')));
  };
  return ['Unsubscribe',
    p(data.enabled ? `Stop receiving “${data.categoryName}” emails?` : `You no longer receive “${data.categoryName}” emails.`),
    h('div', { class: 'row' },
      data.enabled ? action('Unsubscribe', stop('/mail/unsubscribe', `You will not get “${data.categoryName}” emails anymore.`), { class: '' }) : undefined,
      action('Stop all optional emails', stop('/mail/unsubscribe/all', 'You will only get emails about your account and its security.')))];
}

async function notes() {
  const page = Math.max(0, Number(new URLSearchParams(location.search).get('page')) || 0);
  const { data } = await api('GET', `/notes?page=${page}&size=10&sort=id,desc`);
  const fields = (note) => [
    { name: 'title', label: 'Title', maxlength: 200, value: note?.title },
    { name: 'body', label: 'Text', tag: 'textarea', rows: 4, maxlength: 10000, required: false, value: note?.body },
  ];

  const item = (note) => {
    const element = h('li', {}, h('h2', {}, note.title), h('p', { class: 'note' }, note.body ?? ''), h('div', { class: 'row' },
      action('Edit', async () => {
        // If-Match makes the API refuse the save when the note changed after this read.
        const { data: current, etag } = await api('GET', `/notes/${note.id}`);
        element.replaceChildren(form('Save', fields(current), async (body) => {
          await api('PUT', `/notes/${note.id}`, body, { 'If-Match': etag });
          await route();
          say('Note saved.');
        }), action('Cancel', route));
        element.querySelector('input').focus();
      }, { 'aria-label': `Edit ${note.title}` }),
      action('Delete', async () => {
        if (!confirm(`Delete “${note.title}”?`)) return;
        await api('DELETE', `/notes/${note.id}`);
        await route();
        say('Note deleted.');
      }, { 'aria-label': `Delete ${note.title}` })));
    return element;
  };

  return ['Notes',
    form('Add note', fields(), async (body) => {
      await api('POST', '/notes', body);
      if (page) go('/');
      else await route();
      say('Note added.');
    }),
    data.content.length ? h('ul', { class: 'list' }, data.content.map(item)) : p('No notes here yet. Add your first one above.'),
    data.page.totalPages > 1 ? h('nav', { 'aria-label': 'Pages' },
      page > 0 ? link(`/?page=${page - 1}`, 'Previous') : undefined,
      `Page ${page + 1} of ${data.page.totalPages}`,
      page + 1 < data.page.totalPages ? link(`/?page=${page + 1}`, 'Next') : undefined) : undefined];
}

async function emails() {
  const { data } = await api('GET', '/users/me/email-preferences');
  return ['Email settings', p('Emails about your account and its security are always sent.'),
    form('Save', data.map((category) => (
      { name: category.category, label: category.name, hint: category.description, type: 'checkbox', value: category.enabled }
    )), async (choices) => {
      await api('PUT', '/users/me/email-preferences', choices);
      say('Email settings saved.');
    })];
}

async function sessions() {
  const { data } = await api('GET', '/users/me/sessions');
  return ['Where you are logged in',
    p('Log out any session you do not recognize, then ', link('/forgot-password', 'change your password'), '.'),
    h('ul', { class: 'list' }, data.map((session) => h('li', {},
      h('h2', {}, session.current ? 'This browser' : session.ipAddress ?? 'Unknown address'),
      p(session.userAgent ?? 'Unknown browser'),
      p(`${session.ipAddress ?? ''} Last used ${when(session.lastUsedAt)}`),
      session.current ? undefined : action('Log out', async () => {
        await api('DELETE', `/users/me/sessions/${session.id}`);
        await route();
        say('That session is logged out.');
      }, { 'aria-label': `Log out the session from ${session.ipAddress}, last used ${when(session.lastUsedAt)}` })))),
    data.length > 1 ? action('Log out all other sessions', async () => {
      await api('DELETE', '/users/me/sessions');
      await route();
      say('Every other session is logged out.');
    }) : undefined];
}

function security() {
  const password = { name: 'currentPassword', label: 'Current password', type: 'password', autocomplete: 'current-password' };
  const code = { name: 'code', label: 'Authentication code', autocomplete: 'one-time-code' };
  if (me.mfaEnabled) {
    return ['Two-factor authentication', p('Two-factor authentication is on.'),
      form('Turn off', [password, { ...code, hint: 'From your authenticator app, or a recovery code.' }], async (body) => {
        await api('DELETE', '/users/me/mfa/totp', body);
        me = undefined;
        await route();
        say('Two-factor authentication is off.');
      })];
  }
  return ['Two-factor authentication', p('Ask for a code from an authenticator app at every login.'),
    action('Set up', async () => {
      const { data } = await api('POST', '/users/me/mfa/totp');
      // shortcut: the key as text and a link, no QR code; add a QR library to encode otpauthUri in a real frontend.
      show('Two-factor authentication',
        p('Add this key to your authenticator app: ', h('code', {}, data.secret)),
        p('On a phone, ', link(data.otpauthUri, 'open it in the app'), '.'),
        form('Turn on', [password, { ...code, hint: 'The 6 digits the app shows now.' }], async (body) => {
          const { data: { recoveryCodes } } = await api('POST', '/users/me/mfa/totp/confirm', body);
          me = undefined;
          show('Save your recovery codes', p('Each one replaces a code from the app once. They are not shown again.'),
            h('ul', {}, recoveryCodes.map((recovery) => h('li', {}, h('code', {}, recovery)))),
            p(link('/', 'I saved them')));
        }));
    }, { class: '' })];
}

// --- Routing ---

const pages = {
  '/login': { open: login },
  '/sign-up': { open: signUp },
  '/verify-email': { open: verifyEmail },
  '/forgot-password': { open: forgotPassword },
  '/reset-password': { open: resetPassword },
  '/unsubscribe': { open: unsubscribe },
  '/': { open: notes, title: 'Notes', account: true },
  '/settings/emails': { open: emails, title: 'Emails', account: true },
  '/settings/sessions': { open: sessions, title: 'Sessions', account: true },
  '/settings/security': { open: security, title: 'Two-factor', account: true },
};

function show(title, ...content) {
  const heading = h('h1', { tabindex: -1 }, title);
  document.title = `${title} · Example frontend`;
  main.replaceChildren(heading, ...content.filter((child) => child !== undefined));
  heading.focus(); // so a screen reader announces the new page
}

function showNav() {
  const links = me
    ? Object.entries(pages).filter(([, page]) => page.account).map(([path, page]) => [path, page.title])
    : [['/login', 'Log in'], ['/sign-up', 'Sign up']];
  nav.replaceChildren(...links.map(([href, text]) =>
    h('a', { href, 'aria-current': href === location.pathname ? 'page' : undefined }, text)));
  if (me) {
    nav.append(action(`Log out ${me.username}`, async () => {
      await api('POST', '/auth/logout');
      me = null;
      go('/login');
      say('You are logged out.');
    }));
  }
}

let latest = 0;

/** Renders the page of the current URL. A slower, older navigation never replaces a newer one. */
async function route() {
  const current = ++latest;
  say('');
  const page = pages[location.pathname];
  let content;
  try {
    if (me === undefined) {
      me = await api('GET', '/users/me').then(({ data }) => data, (problem) => {
        if (problem.status === 401) return null;
        throw problem;
      });
    }
    if (!page) content = ['Page not found', p(link('/', 'Go to the start page'))];
    else if (page.account && !me) content = login();
    else content = await page.open(new URLSearchParams(location.search).get('token'));
  } catch (problem) {
    if (current !== latest) return;
    failed(problem, (message) => {
      content = ['That did not work', h('p', { class: 'error' }, message), action('Try again', route)];
    });
  }
  if (current !== latest || !content) return;
  showNav();
  show(...content);
}

function go(url) {
  history.pushState(null, '', url);
  return route();
}

document.addEventListener('click', (event) => {
  const anchor = event.target.closest('a');
  const plain = event.button === 0 && !event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey;
  if (!anchor || !plain || anchor.origin !== location.origin) return;
  event.preventDefault();
  if (anchor.hash) main.focus(); // the skip link
  else go(anchor.href);
});
window.addEventListener('popstate', route);
route();
