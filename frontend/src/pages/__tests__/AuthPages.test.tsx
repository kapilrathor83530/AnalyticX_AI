import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { BrowserRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../../contexts/AuthContext'
import { authService } from '../../services/authService'
import LoginPage from '../LoginPage'
import RegisterPage from '../RegisterPage'

function renderWithAuth(ui: React.ReactElement) {
  return render(
    <BrowserRouter>
      <AuthProvider>{ui}</AuthProvider>
    </BrowserRouter>
  )
}

describe('Authentication Pages', () => {
  beforeEach(() => {
    vi.spyOn(authService, 'getGoogleConfig').mockResolvedValue({
      configured: false,
      client_id: null,
      email_delivery_configured: true,
      instructions: 'Mocked default',
    })
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('renders LoginPage without exposing demo credentials on screen', () => {
    renderWithAuth(<LoginPage />)
    expect(screen.getByText('Welcome Back')).toBeDefined()
    // Defaults to Email OTP mode on initial render before server config loads
    expect(screen.getByPlaceholderText('Enter your email address')).toBeDefined()
    expect(screen.getByText('Send Verification Code')).toBeDefined()
    expect(screen.queryByText('Fill Demo')).toBeNull()
    expect(screen.queryByText(/demo@analyticx\.ai/i)).toBeNull()
    expect(screen.queryByText(/analyticx123/i)).toBeNull()
  })

  it('allows toggling between Password and Email OTP mode on LoginPage', () => {
    renderWithAuth(<LoginPage />)
    expect(screen.getByText('Continue with Google')).toBeDefined()

    // Switch to Password
    const pwdTab = screen.getByText('Email & Password')
    fireEvent.click(pwdTab)
    expect(screen.getByPlaceholderText('analyst@example.com')).toBeDefined()

    // Switch back to Email OTP
    const otpTab = screen.getByText('Email Code (OTP)')
    fireEvent.click(otpTab)
    expect(screen.getByPlaceholderText('Enter your email address')).toBeDefined()
    expect(screen.getByText('Send Verification Code')).toBeDefined()
  })

  it('renders RegisterPage with full name, email, and password confirmation', () => {
    renderWithAuth(<RegisterPage />)
    expect(screen.getByRole('heading', { name: 'Create Account' })).toBeDefined()
    expect(screen.getByPlaceholderText('Full Name')).toBeDefined()
    expect(screen.getByPlaceholderText('analyst@example.com')).toBeDefined()
    expect(screen.getByPlaceholderText('Minimum 8 characters')).toBeDefined()
    expect(screen.getByPlaceholderText('Repeat your password')).toBeDefined()
    expect(screen.getByText('At least 8 characters')).toBeDefined()
  })

  it('auto-switches LoginPage to Email & Password when server email delivery is unavailable', async () => {
    vi.spyOn(authService, 'getGoogleConfig').mockResolvedValue({
      configured: false,
      client_id: null,
      email_delivery_configured: false,
      instructions: 'Not configured',
    })

    renderWithAuth(<LoginPage />)

    await waitFor(() => {
      expect(screen.getByPlaceholderText('analyst@example.com')).toBeDefined()
      expect(screen.getByPlaceholderText('••••••••')).toBeDefined()
    })
  })

  it('creates Password Account on RegisterPage via /auth/register without requiring SMTP OTP', async () => {
    vi.spyOn(authService, 'getGoogleConfig').mockResolvedValue({
      configured: false,
      client_id: null,
      email_delivery_configured: false,
      instructions: 'Not configured',
    })
    const regSpy = vi.spyOn(authService, 'register').mockResolvedValue({
      access_token: 'jwt-token',
      refresh_token: 'refresh-token',
      token_type: 'bearer',
      user: {
        id: 2,
        email: 'newuser@example.com',
        full_name: 'New User',
        is_active: true,
        is_verified: false,
        role: 'Data Analyst',
        primary_goal: [],
        experience_level: 'Intermediate',
        preferences: { theme: 'dark' },
        onboarding_completed: false,
        created_at: new Date().toISOString(),
      },
    })
    const signupSpy = vi.spyOn(authService, 'signup')

    renderWithAuth(<RegisterPage />)

    fireEvent.change(screen.getByPlaceholderText('Full Name'), { target: { value: 'New User' } })
    fireEvent.change(screen.getByPlaceholderText('analyst@example.com'), { target: { value: 'newuser@example.com' } })
    fireEvent.change(screen.getByPlaceholderText('Minimum 8 characters'), { target: { value: 'StrongPass1!' } })
    fireEvent.change(screen.getByPlaceholderText('Repeat your password'), { target: { value: 'StrongPass1!' } })

    fireEvent.click(screen.getByRole('button', { name: /Create Account/i }))

    await waitFor(() => {
      expect(regSpy).toHaveBeenCalledWith('newuser@example.com', 'StrongPass1!', 'New User')
    })
    expect(signupSpy).not.toHaveBeenCalled()
  })

  it('prompts for 2-Step Verification code when backend returns two_factor_required', async () => {
    vi.spyOn(authService, 'getGoogleConfig').mockResolvedValue({
      configured: false,
      client_id: null,
      email_delivery_configured: false,
      instructions: 'Disabled',
    })
    vi.spyOn(authService, 'login').mockResolvedValue({
      two_factor_required: true,
      two_factor_method: 'totp',
      challenge_token: 'pending-2fa-jwt',
      masked_email: 'u***@example.com',
      message: 'Enter code',
    })

    renderWithAuth(<LoginPage />)

    await waitFor(() => {
      expect(screen.getByPlaceholderText('analyst@example.com')).toBeDefined()
    })

    fireEvent.change(screen.getByPlaceholderText('analyst@example.com'), { target: { value: 'user@example.com' } })
    fireEvent.change(screen.getByPlaceholderText('••••••••'), { target: { value: 'StrongPass1!' } })
    fireEvent.click(screen.getByRole('button', { name: /Sign In to Workspace/i }))

    await waitFor(() => {
      expect(screen.getByText('2-Step Verification')).toBeDefined()
      expect(screen.getByPlaceholderText('••••••')).toBeDefined()
    })
  })
})
