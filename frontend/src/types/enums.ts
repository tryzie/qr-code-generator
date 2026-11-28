// Mirrors com.eventdrop.constants.AppConstants
export enum Role { ADMIN = 'ADMIN', HOST = 'HOST' }
export enum UserStatus { ACTIVE = 'ACTIVE', INACTIVE = 'INACTIVE', SUSPENDED = 'SUSPENDED' }
export enum EventStatus { DRAFT = 'DRAFT', ACTIVE = 'ACTIVE', CLOSED = 'CLOSED', ARCHIVED = 'ARCHIVED' }
export enum IdentificationStatus { ACTIVE = 'ACTIVE', INACTIVE = 'INACTIVE' }
export enum IdentificationField { NAME = 'NAME', EMAIL = 'EMAIL', PHONE = 'PHONE' }
export enum VerificationMethod { NONE = 'NONE', EMAIL_OTP = 'EMAIL_OTP', SMS_OTP = 'SMS_OTP' }
export enum ModerationMode { AUTO_APPROVE = 'AUTO_APPROVE', MANUAL = 'MANUAL' }
export enum ModerationStatus { PENDING = 'PENDING', APPROVED = 'APPROVED', REJECTED = 'REJECTED' }
export enum GalleryVisibility { HOST_ONLY = 'HOST_ONLY', GUESTS = 'GUESTS', PUBLIC = 'PUBLIC' }
export enum MediaType { IMAGE = 'IMAGE', VIDEO = 'VIDEO' }
export enum SyncStatus { LOCAL = 'LOCAL', PENDING = 'PENDING', SYNCED = 'SYNCED', FAILED = 'FAILED' }
export type AccountState = 'ACTIVE' | 'EXPIRED' | 'NOT_YET_VALID' | 'INACTIVE' | 'SUSPENDED';
